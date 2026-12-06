#include "serial_udp_bridge.h"

// Kernel UAPI only: including libc termios.h here would redefine termios.
#include <asm/termbits.h>
#include <asm/ioctls.h>
#include <arpa/inet.h>
#include <fcntl.h>
#include <net/if.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <unistd.h>
#include <algorithm>
#include <array>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <utility>

namespace {
struct Fd {
    int value;
    explicit Fd(int fd) : value(fd) {}
    ~Fd() { if (value >= 0) close(value); }
    Fd(const Fd &) = delete;
    Fd &operator=(const Fd &) = delete;
};
bool same(const SerialUdpConfig &a, const SerialUdpConfig &b) {
    return a.enabled == b.enabled && a.baud == b.baud &&
           a.host == b.host && a.port == b.port;
}
}

SerialUdpBridge::SerialUdpBridge(std::string device, std::string interface)
    : device_(std::move(device)), interface_(std::move(interface)) {}

SerialUdpBridge::~SerialUdpBridge() {
    std::lock_guard<std::mutex> lock(configure_mutex_);
    stop();
}

void SerialUdpBridge::stop() {
    {
        std::lock_guard<std::mutex> lock(wait_mutex_);
        stopping_ = true;
    }
    wake_.notify_all();
    if (worker_.joinable()) worker_.join();
}

void SerialUdpBridge::configure(const SerialUdpConfig &config, bool active) {
    std::lock_guard<std::mutex> lock(configure_mutex_);
    if (configured_ && same(config_, config) && active_ == active) return;
    stop();
    config_ = config;
    active_ = active;
    configured_ = true;
    if (config.enabled && active) {
        stopping_ = false;
        try {
            worker_ = std::thread(&SerialUdpBridge::run, this, config);
        } catch (...) {
            stopping_ = true;
            configured_ = false;
            throw;
        }
    }
}

bool SerialUdpBridge::retry() {
    std::unique_lock<std::mutex> lock(wait_mutex_);
    wake_.wait_for(lock, std::chrono::milliseconds(250),
                   [this] { return stopping_.load(); });
    return !stopping_;
}

void SerialUdpBridge::run(SerialUdpConfig config) {
    sockaddr_in destination{};
    destination.sin_family = AF_INET;
    if (config.baud <= 0 || config.port <= 0 || config.port > 65535 ||
        interface_.size() >= IFNAMSIZ ||
        interface_.find('\0') != std::string::npos ||
        config.host.find('\0') != std::string::npos ||
        inet_pton(AF_INET, config.host.c_str(), &destination.sin_addr) != 1) {
        std::fprintf(stderr, "SerialUdpBridge: invalid baud, IPv4 address, port or interface\n");
        return;
    }
    destination.sin_port = htons(static_cast<unsigned short>(config.port));
    bool reported = false;
    while (!stopping_) {
        Fd udp(socket(AF_INET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0));
        // interface_ 为空: 仅主机/CI 测试使用, 不绑定网卡; 生产路径恒为 tun_hub。
        const bool bind_device = !interface_.empty();
        if (udp.value < 0 ||
            (bind_device &&
             setsockopt(udp.value, SOL_SOCKET, SO_BINDTODEVICE, interface_.c_str(),
                        static_cast<socklen_t>(interface_.size() + 1)) < 0) ||
            connect(udp.value, reinterpret_cast<const sockaddr *>(&destination),
                    sizeof(destination)) < 0) {
            if (!reported) {
                std::fprintf(stderr, "SerialUdpBridge: UDP setup on %s failed (errno=%d); retrying\n",
                             bind_device ? interface_.c_str() : "<any>", errno);
                reported = true;
            }
            if (!retry()) return;
            continue;
        }
        // O_RDWR: 双向透传 —— 串口既要读(串口->UDP), 也要写(UDP->串口)
        Fd serial(open(device_.c_str(), O_RDWR | O_NONBLOCK | O_NOCTTY | O_CLOEXEC));
        termios2 settings{};
        bool setup = serial.value >= 0 && ioctl(serial.value, TCGETS2, &settings) == 0;
        if (setup) {
            settings.c_iflag = 0;
            settings.c_oflag = 0;
            settings.c_lflag = 0;
            settings.c_cflag &= ~(CBAUD | CIBAUD | CSIZE | PARENB | PARODD | CSTOPB | CRTSCTS);
            settings.c_cflag |= BOTHER | CS8 | CLOCAL | CREAD;
            settings.c_ispeed = static_cast<unsigned int>(config.baud);
            settings.c_ospeed = static_cast<unsigned int>(config.baud);
            settings.c_cc[VMIN] = 0;
            settings.c_cc[VTIME] = 0;
            setup = ioctl(serial.value, TCSETS2, &settings) == 0 &&
                    ioctl(serial.value, TCFLSH, TCIFLUSH) == 0;
        }
        if (!setup) {
            if (!reported) {
                std::fprintf(stderr, "SerialUdpBridge: serial setup for %s failed (errno=%d); retrying\n",
                             device_.c_str(), errno);
                reported = true;
            }
            if (!retry()) return;
            continue;
        }
        reported = false;
        std::array<char, 1024> buffer{};
        std::size_t used = 0;
        auto last_read = std::chrono::steady_clock::now();
        bool failed = false;
        while (!stopping_ && !failed) {
            // 双向: 同时关注串口可读(串口->UDP) 与 UDP 可读(UDP->串口)
            pollfd fds[2] = {{serial.value, POLLIN, 0}, {udp.value, POLLIN, 0}};
            const auto now = std::chrono::steady_clock::now();
            const int timeout = used ? std::max(0, 2 - static_cast<int>(
                std::chrono::duration_cast<std::chrono::milliseconds>(now - last_read).count())) : 20;
            const int result = poll(fds, 2, timeout);
            if (result < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (fds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) break;
            // UDP 侧的异步错误 (典型: 目标端口还没监听 -> ICMP port unreachable) 只清错误码。
            // 不能在这里拆桥重来: 重建会关串口并 TCFLSH 丢掉上行缓存, 实测 1.5s 能抖 5 次。
            if (fds[1].revents & (POLLERR | POLLHUP | POLLNVAL)) {
                char discard[64];
                (void)recv(udp.value, discard, sizeof(discard), MSG_DONTWAIT);
            }
            // ── UDP -> 串口 (反向) ──
            if (fds[1].revents & POLLIN) {
                std::array<char, 1024> downlink{};
                const auto n = recv(udp.value, downlink.data(), downlink.size(), MSG_DONTWAIT);
                if (n > 0) {
                    std::size_t off = 0;
                    while (off < static_cast<std::size_t>(n) && !stopping_) {
                        const auto w = write(serial.value, downlink.data() + off,
                                             static_cast<std::size_t>(n) - off);
                        if (w > 0) { off += static_cast<std::size_t>(w); continue; }
                        if (w < 0 && errno == EINTR) continue;
                        if (w < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                            pollfd writable{serial.value, POLLOUT, 0};
                            const int r = poll(&writable, 1, 20);
                            if (r >= 0 && !(writable.revents & (POLLERR | POLLHUP | POLLNVAL))) continue;
                            if (r < 0 && errno == EINTR) continue;
                        }
                        failed = true;
                        break;
                    }
                } else if (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR &&
                           errno != ECONNREFUSED && errno != EHOSTUNREACH &&
                           errno != ENETUNREACH) {
                    // 上面三个是 ICMP 反馈的"对端不可达", 属于可恢复状态, 不触发重连。
                    failed = true;
                }
            }
            if (fds[0].revents & POLLIN) {
                const auto n = read(serial.value, buffer.data() + used, buffer.size() - used);
                if (n > 0) {
                    used += static_cast<std::size_t>(n);
                    last_read = std::chrono::steady_clock::now();
                } else if (n == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) {
                    break;
                }
            }
            if (used && (used == buffer.size() ||
                std::chrono::steady_clock::now() - last_read >= std::chrono::milliseconds(2))) {
                // Retry transient backpressure without reading past the bounded buffer.
                while (!stopping_) {
                    const auto n = send(udp.value, buffer.data(), used, MSG_DONTWAIT | MSG_NOSIGNAL);
                    if (n == static_cast<ssize_t>(used)) { used = 0; break; }
                    if (n < 0 && errno == EINTR) continue;
                    if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                        pollfd writable{udp.value, POLLOUT, 0};
                        const int r = poll(&writable, 1, 20);
                        if (r >= 0 && !(writable.revents & (POLLERR | POLLHUP | POLLNVAL))) continue;
                        if (r < 0 && errno == EINTR) continue;
                    }
                    failed = true;
                    break;
                }
            }
        }
        if (!retry()) return;
    }
}
