#include "serial_udp_bridge.h"

#include <asm/termbits.h>
#include <asm/ioctls.h>
#include <arpa/inet.h>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/inotify.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <chrono>
#include <cerrno>
#include <cstdlib>
#include <iostream>
#include <stdexcept>
#include <string>
#include <thread>

namespace {
void check(bool ok, const char *message) {
    if (!ok) throw std::runtime_error(message);
}
struct Pty {
    int fd = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    std::string path;
    Pty() {
        check(fd >= 0 && grantpt(fd) == 0 && unlockpt(fd) == 0, "create PTY");
        path = ptsname(fd);
    }
    ~Pty() { close(fd); }
};
struct Receiver {
    int fd = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    int port;
    Receiver() {
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        check(fd >= 0 && bind(fd, reinterpret_cast<sockaddr *>(&a), sizeof(a)) == 0, "bind UDP");
        socklen_t n = sizeof(a);
        check(getsockname(fd, reinterpret_cast<sockaddr *>(&a), &n) == 0, "UDP port");
        port = ntohs(a.sin_port);
    }
    ~Receiver() { close(fd); }
    std::string receive(std::size_t count, int timeout = 1000) {
        std::string result;
        const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout);
        while (result.size() < count && std::chrono::steady_clock::now() < end) {
            pollfd p{fd, POLLIN, 0};
            if (poll(&p, 1, 10) > 0) {
                char data[2048];
                auto n = recv(fd, data, sizeof(data), 0);
                check(n > 0 && n <= 1024, "datagram size <= 1024");
                result.append(data, static_cast<std::size_t>(n));
            }
        }
        return result;
    }
    // 学到桥的临时源端口: 桥用的是 connect 的 UDP socket, 回包必须发回该地址
    sockaddr_in sender(int timeout = 1000) {
        const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout);
        while (std::chrono::steady_clock::now() < end) {
            pollfd p{fd, POLLIN, 0};
            if (poll(&p, 1, 10) > 0) {
                char data[2048];
                sockaddr_in from{};
                socklen_t from_len = sizeof(from);
                if (recvfrom(fd, data, sizeof(data), 0,
                             reinterpret_cast<sockaddr *>(&from), &from_len) > 0)
                    return from;
            }
        }
        throw std::runtime_error("no uplink datagram to learn sender");
    }
    ssize_t sendTo(const sockaddr_in &to, const std::string &data) {
        return sendto(fd, data.data(), data.size(), 0,
                      reinterpret_cast<const sockaddr *>(&to), sizeof(to));
    }
};
void sendBytes(Pty &pty, const std::string &data) {
    std::size_t offset = 0;
    while (offset < data.size()) {
        auto n = write(pty.fd, data.data() + offset, data.size() - offset);
        check(n > 0, "PTY write");
        offset += static_cast<std::size_t>(n);
    }
}
void ready() { std::this_thread::sleep_for(std::chrono::milliseconds(100)); }
// 读取 master 端收到的字节 (即桥写进串口的数据), 用于验证反向通路
std::string readBytes(int fd, std::size_t count, int timeout = 1000) {
    std::string result;
    const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout);
    while (result.size() < count && std::chrono::steady_clock::now() < end) {
        pollfd p{fd, POLLIN, 0};
        if (poll(&p, 1, 10) > 0 && (p.revents & POLLIN)) {
            char data[4096];
            const auto n = read(fd, data, sizeof(data));
            if (n > 0) result.append(data, static_cast<std::size_t>(n));
        }
    }
    return result;
}
}

int main() {
    try {
        Pty pty;
        Receiver first, second;
        SerialUdpConfig config;
        config.enabled = true;
        config.host = "127.0.0.1";
        config.port = first.port;
        config.baud = 123457;
        SerialUdpBridge bridge(pty.path, "lo");
        bridge.configure(config, true);
        ready();
        int probe = open(pty.path.c_str(), O_RDONLY | O_NOCTTY | O_CLOEXEC);
        termios2 settings{};
        check(probe >= 0 && ioctl(probe, TCGETS2, &settings) == 0,
              "read serial settings");
        close(probe);
        check(settings.c_ispeed == 123457 && settings.c_ospeed == 123457 &&
              (settings.c_cflag & CSIZE) == CS8 &&
              !(settings.c_cflag & (PARENB | CSTOPB | CRTSCTS)) &&
              settings.c_lflag == 0 && settings.c_iflag == 0,
              "arbitrary baud and raw 8N1");
        std::string bytes;
        for (int i = 0; i < 4097; ++i) bytes += static_cast<char>(i % 256);
        sendBytes(pty, bytes);
        check(first.receive(bytes.size()) == bytes, "binary UART to UDP equality and chunking");
        int monitor = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
        check(monitor >= 0 && inotify_add_watch(monitor, pty.path.c_str(), IN_OPEN | IN_CLOSE_NOWRITE) >= 0,
              "watch serial open/close");
        bridge.configure(config, true);
        sendBytes(pty, "same configuration");
        check(first.receive(18) == "same configuration", "unchanged configuration keeps running");
        char events[1024];
        check(read(monitor, events, sizeof(events)) < 0 && errno == EAGAIN,
              "same configuration does not reopen serial");
        close(monitor);
        auto start = std::chrono::steady_clock::now();
        bridge.configure(config, false);
        check(std::chrono::steady_clock::now() - start < std::chrono::milliseconds(250), "bounded stop");
        sendBytes(pty, "discard while stopped");
        check(first.receive(1, 50).empty(), "inactive produces no UDP");
        config.port = second.port;
        bridge.configure(config, true);
        ready();
        sendBytes(pty, "restarted");
        check(second.receive(9) == "restarted", "restart and destination switch");
        config.port = first.port;
        config.baud = 230401;
        bridge.configure(config, true);
        ready();
        sendBytes(pty, "changed");
        check(first.receive(7) == "changed", "live config switch");
        config.enabled = false;
        bridge.configure(config, true);
        sendBytes(pty, "disabled");
        check(first.receive(1, 50).empty(), "disabled produces no UDP");
        config.enabled = true;
        {
            SerialUdpBridge invalid(pty.path, "no_such_iface");
            invalid.configure(config, true);
            ready();
            sendBytes(pty, "must not leak");
            check(first.receive(1, 50).empty(), "failed device binding cannot fall back");
        }
        // ── 反向: UDP -> 串口 ──
        // 生产上绑定 tun_hub; 主机测试里绑定的网卡收不到本机回环回包 (自环包没有真实 ingress
        // ifindex), 所以这里传空网卡, 只验证下行逻辑本身。
        {
            Pty rev;
            Receiver ground;
            SerialUdpConfig down = config;
            down.enabled = true;
            down.host = "127.0.0.1";
            down.port = ground.port;
            down.baud = 115200;
            SerialUdpBridge reverse(rev.path, "");
            reverse.configure(down, true);
            ready();

            sendBytes(rev, "up");
            const sockaddr_in peer = ground.sender();
            check(peer.sin_port != 0, "learn bridge source port");

            std::string payload;
            for (int i = 0; i < 1000; ++i) payload += static_cast<char>('A' + i % 26);
            check(ground.sendTo(peer, payload) == static_cast<ssize_t>(payload.size()),
                  "ground station reply");
            check(readBytes(rev.fd, payload.size()) == payload, "UDP -> UART byte equality");

            // 背压: 连发 16KB 且先不读串口, 部分写 + EAGAIN 分支不能丢字节
            std::string flood;
            for (int part = 0; part < 16; ++part)
                for (int i = 0; i < 1024; ++i)
                    flood += static_cast<char>((part * 7 + i) % 256);
            for (std::size_t off = 0; off < flood.size(); off += 1024)
                check(ground.sendTo(peer, flood.substr(off, 1024)) == 1024, "flood datagram");
            std::this_thread::sleep_for(std::chrono::milliseconds(300));
            check(readBytes(rev.fd, flood.size(), 3000) == flood,
                  "16KB downlink intact under tty backpressure");

            // 非对端来源必须被丢弃 (connect 语义)
            Receiver stranger;
            sockaddr_in fake = peer;
            check(stranger.sendTo(fake, "EVIL") == 4, "stranger datagram");
            check(readBytes(rev.fd, 4, 300).empty(), "foreign source cannot reach serial");
        }
        // 目标端还没监听时, ICMP 不可达不能让桥反复重开串口 (修复前 1.5s 抖 5 次)
        {
            Pty quiet;
            int reserved = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
            sockaddr_in dead{};
            dead.sin_family = AF_INET;
            dead.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
            check(reserved >= 0 &&
                  bind(reserved, reinterpret_cast<sockaddr *>(&dead), sizeof(dead)) == 0,
                  "reserve then release a port");
            socklen_t dead_len = sizeof(dead);
            check(getsockname(reserved, reinterpret_cast<sockaddr *>(&dead), &dead_len) == 0,
                  "closed port");
            const int closed_port = ntohs(dead.sin_port);
            close(reserved);

            SerialUdpConfig down = config;
            down.enabled = true;
            down.host = "127.0.0.1";
            down.port = closed_port;
            down.baud = 115200;
            SerialUdpBridge unreachable(quiet.path, "");
            unreachable.configure(down, true);
            ready();

            int monitor = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
            check(monitor >= 0 &&
                  inotify_add_watch(monitor, quiet.path.c_str(), IN_OPEN) >= 0,
                  "watch serial reopen");
            int reopens = 0;
            const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(1200);
            while (std::chrono::steady_clock::now() < end) {
                sendBytes(quiet, "frame");
                pollfd p{monitor, POLLIN, 0};
                if (poll(&p, 1, 20) > 0) {
                    char events[1024];
                    const auto n = read(monitor, events, sizeof(events));
                    for (int off = 0; off < n;) {
                        auto *event = reinterpret_cast<inotify_event *>(events + off);
                        if (event->mask & IN_OPEN) ++reopens;
                        off += static_cast<int>(sizeof(inotify_event) + event->len);
                    }
                }
            }
            close(monitor);
            check(reopens == 0, "unreachable destination must not reopen serial");
        }
        // Replace an initially missing device with a PTY to exercise retry.
        char directory[] = "/tmp/serial-udp-test-XXXXXX";
        check(mkdtemp(directory) != nullptr, "temporary directory");
        const std::string device = std::string(directory) + "/uart";
        {
            SerialUdpBridge retry(device, "lo");
            retry.configure(config, true);
            ready();
            check(symlink(pty.path.c_str(), device.c_str()) == 0, "attach serial device");
            std::this_thread::sleep_for(std::chrono::milliseconds(400));
            sendBytes(pty, "reconnected");
            check(first.receive(11) == "reconnected", "missing serial device reconnects");
            Pty replacement;
            check(unlink(device.c_str()) == 0 &&
                  symlink(replacement.path.c_str(), device.c_str()) == 0, "replace serial device");
            close(pty.fd);
            pty.fd = -1;
            std::this_thread::sleep_for(std::chrono::milliseconds(600));
            sendBytes(replacement, "after hangup");
            check(first.receive(12) == "after hangup", "serial hangup reconnects");
        }
        unlink(device.c_str());
        rmdir(directory);
        std::cout << "serial_udp_bridge_test: PASS\n";
        return 0;
    } catch (const std::exception &e) {
        std::cerr << "FAIL: " << e.what() << '\n';
        return 1;
    }
}
