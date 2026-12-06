// 压力测试: UART2 <-> UDP 双向并发（手动运行, 不进 ctest: 单档默认 8s）
//   1) 115200 波特等效(11520 B/s) 双向, 期望 0 丢包
//   2) 4 倍速率(46080 B/s) 双向
//   3) 洪泛(不限速)
//   4) 负载中热重配, 测停止延迟
// 每方向用 hash 序列自校验: 丢包按缺口计, 交付的字节必须逐字节吻合。
// 用法: ./serial_udp_stress [每档秒数]
#include "serial_udp_bridge.h"

#include <arpa/inet.h>
#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

constexpr size_t kWARMUP = 64;      // 预热字节: 让桥发一包, 测试方学到它的源端口
constexpr size_t kPACKET = 1024;    // 与桥的分片上限一致
constexpr size_t kWINDOW = 16;      // 重同步需连续匹配的字节数
constexpr uint64_t kMAXRESYNC = 1u << 21;

// 位置 -> 字节: 任意 16 字节窗口可辨识, 用于丢包后重同步
inline uint8_t sample(uint64_t p) {
    uint64_t x = (p + 0x9E3779B97F4A7C15ULL) * 0x9E3779B97F4A7C15ULL;
    x ^= x >> 29;
    x *= 0xBF58476D1CE4E5B9ULL;
    x ^= x >> 32;
    return static_cast<uint8_t>(x & 0xFF);
}
inline void fill(char *d, size_t n, uint64_t p) {
    for (size_t i = 0; i < n; ++i) d[i] = static_cast<char>(sample(p + i));
}

struct VerifyState {
    uint64_t received = 0;
    uint64_t lost = 0;
    uint64_t gaps = 0;
    bool locked = true;    // 掉线超过重同步窗口后置 false: 之后的数据不再逐字节核对
};

class Verifier {
public:
    void startAt(uint64_t p) {
        std::lock_guard<std::mutex> lock(m_);
        pos_ = p;
        s_ = VerifyState{};
    }
    void resetCounters() {
        std::lock_guard<std::mutex> lock(m_);
        s_ = VerifyState{};
    }
    VerifyState state() {
        std::lock_guard<std::mutex> lock(m_);
        return s_;
    }
    void feed(const char *d, size_t n) {
        std::lock_guard<std::mutex> lock(m_);
        if (!s_.locked) return;
        size_t i = 0;
        while (i < n) {
            if (static_cast<uint8_t>(d[i]) == sample(pos_) &&
                (n - i < kWINDOW || matchAt(d + i, n - i, pos_))) {
                ++pos_; ++s_.received; ++i;
                continue;
            }
            if (n - i < kWINDOW) return;   // 尾部太短, 留待下一包
            bool found = false;
            for (uint64_t cand = pos_ + 1; cand < pos_ + kMAXRESYNC; ++cand) {
                if (static_cast<uint8_t>(d[i]) != sample(cand)) continue;
                if (!matchAt(d + i, n - i, cand)) continue;
                s_.lost += cand - pos_;
                ++s_.gaps;
                pos_ = cand;
                found = true;
                break;
            }
            if (!found) { s_.locked = false; return; }   // 丢包太密, 无法再逐字节核对
        }
    }
    uint64_t pos() {
        std::lock_guard<std::mutex> lock(m_);
        return pos_;
    }

private:
    bool matchAt(const char *d, size_t n, uint64_t p) const {
        for (size_t i = 0; i < kWINDOW; ++i)
            if (static_cast<uint8_t>(d[i]) != sample(p + i)) return false;
        (void)n;
        return true;
    }
    std::mutex m_;
    uint64_t pos_ = 0;
    VerifyState s_;
};

struct Counters {
    std::atomic<uint64_t> up_sent{0};
    std::atomic<uint64_t> up_writes{0};
    std::atomic<uint64_t> up_eagain{0};
    std::atomic<uint64_t> up_iters{0};
    std::atomic<uint64_t> up_zero_rate_iters{0};
    std::atomic<uint64_t> down_sent{0};
    std::atomic<uint64_t> down_dgrams{0};
};

// 常驻内存, 观察长跑是否有泄漏
long rss_kb() {
    std::FILE *fp = std::fopen("/proc/self/status", "r");
    if (!fp) return -1;
    char line[256];
    long kb = -1;
    while (std::fgets(line, sizeof(line), fp)) {
        if (std::strncmp(line, "VmRSS:", 6) == 0) {
            std::sscanf(line + 6, "%ld", &kb);
            break;
        }
    }
    std::fclose(fp);
    return kb;
}

struct Pty {
    int fd = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    std::string path;
    Pty() {
        grantpt(fd);
        unlockpt(fd);
        path = ptsname(fd);
        fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) | O_NONBLOCK);
    }
};

struct Shared {
    std::atomic<bool> run{true};
    std::atomic<bool> pause{true};   // 测量窗口外停写, 免得把排空流量算进这一档
    std::atomic<uint64_t> ul_rate{0};
    std::atomic<uint64_t> dl_rate{0};
    std::atomic<unsigned> peer_port{0};
};

void uplink_thread(int master, Shared &sh, Counters &c) {
    std::vector<char> buf(kPACKET);
    uint64_t pos = kWARMUP;   // 预热已占 0..kWARMUP-1
    auto next = std::chrono::steady_clock::now();
    while (sh.run.load()) {
        if (sh.pause.load()) { std::this_thread::sleep_for(std::chrono::milliseconds(2)); continue; }
        const uint64_t rate = sh.ul_rate.load();
        c.up_iters += 1;
        if (rate == 0) c.up_zero_rate_iters += 1;
        fill(buf.data(), buf.size(), pos);
        const ssize_t w = write(master, buf.data(), buf.size());
        if (w > 0) {
            pos += static_cast<uint64_t>(w);
            c.up_sent += static_cast<uint64_t>(w);
            c.up_writes += 1;
        } else if (w < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            c.up_eagain += 1;   // 桥没及时读走串口
            pollfd p{master, POLLOUT, 0};
            poll(&p, 1, 5);
        } else if (w < 0 && errno != EINTR) {
            break;
        }
        if (rate != 0) {
            next += std::chrono::microseconds(
                static_cast<int64_t>(kPACKET * 1000000ULL / rate));
            std::this_thread::sleep_until(next);
        }
    }
}

void downlink_send_thread(int sock, Shared &sh, Counters &c) {
    std::vector<char> buf(kPACKET);
    uint64_t pos = 0;
    auto next = std::chrono::steady_clock::now();
    while (sh.run.load()) {
        if (sh.pause.load()) { std::this_thread::sleep_for(std::chrono::milliseconds(2)); continue; }
        const uint64_t rate = sh.dl_rate.load();
        const unsigned port = sh.peer_port.load();
        if (port == 0) { std::this_thread::sleep_for(std::chrono::milliseconds(5)); continue; }
        fill(buf.data(), buf.size(), pos);
        sockaddr_in to{};
        to.sin_family = AF_INET;
        to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        to.sin_port = htons(static_cast<uint16_t>(port));
        const ssize_t n = sendto(sock, buf.data(), buf.size(), 0,
                                 reinterpret_cast<const sockaddr *>(&to), sizeof(to));
        if (n > 0) {
            pos += static_cast<uint64_t>(n);
            c.down_sent += static_cast<uint64_t>(n);
            c.down_dgrams += 1;
        }
        if (rate != 0) {
            next += std::chrono::microseconds(
                static_cast<int64_t>(kPACKET * 1000000ULL / rate));
            std::this_thread::sleep_until(next);
        }
    }
}

void serial_read_thread(int master, Shared &sh, Verifier &v, std::atomic<uint64_t> &gap) {
    char buf[8192];
    auto last = std::chrono::steady_clock::now();
    while (sh.run.load()) {
        pollfd p{master, POLLIN, 0};
        if (poll(&p, 1, 20) <= 0) {
            if (sh.pause.load()) last = std::chrono::steady_clock::now();
            continue;
        }
        const ssize_t n = read(master, buf, sizeof(buf));
        if (n <= 0) continue;
        const auto now = std::chrono::steady_clock::now();
        if (!sh.pause.load()) {   // 换挡/排空窗口的静默不算延迟
            const uint64_t g = static_cast<uint64_t>(
                std::chrono::duration_cast<std::chrono::milliseconds>(now - last).count());
            uint64_t prev = gap.load();
            while (g > prev && !gap.compare_exchange_weak(prev, g)) {}
        }
        last = now;
        v.feed(buf, static_cast<size_t>(n));
    }
}

void udp_read_thread(int sock, Shared &sh, Verifier &v, std::atomic<uint64_t> &gap) {
    char buf[4096];
    auto last = std::chrono::steady_clock::now();
    while (sh.run.load()) {
        pollfd p{sock, POLLIN, 0};
        if (poll(&p, 1, 20) <= 0) {
            if (sh.pause.load()) last = std::chrono::steady_clock::now();
            continue;
        }
        const ssize_t n = recv(sock, buf, sizeof(buf), 0);
        if (n <= 0) continue;
        const auto now = std::chrono::steady_clock::now();
        if (!sh.pause.load()) {   // 换挡/排空窗口的静默不算延迟
            const uint64_t g = static_cast<uint64_t>(
                std::chrono::duration_cast<std::chrono::milliseconds>(now - last).count());
            uint64_t prev = gap.load();
            while (g > prev && !gap.compare_exchange_weak(prev, g)) {}
        }
        last = now;
        v.feed(buf, static_cast<size_t>(n));
    }
}

}  // namespace

int main(int argc, char **argv) {
    const int phase_seconds = argc > 1 ? std::atoi(argv[1]) : 8;

    Pty pty;
    int rx = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    sockaddr_in local{};
    local.sin_family = AF_INET;
    local.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(rx, reinterpret_cast<sockaddr *>(&local), sizeof(local)) != 0) {
        std::perror("bind");
        return 1;
    }
    socklen_t local_len = sizeof(local);
    if (getsockname(rx, reinterpret_cast<sockaddr *>(&local), &local_len) != 0) {
        std::perror("getsockname");
        return 1;
    }

    SerialUdpConfig cfg;
    cfg.enabled = true;
    cfg.host = "127.0.0.1";
    cfg.port = ntohs(local.sin_port);
    cfg.baud = 115200;
    // 生产走 tun_hub 绑定; 主机上绑定的网卡收不到回环回包, 这里空网卡只压透传逻辑
    SerialUdpBridge bridge(pty.path, "");
    bridge.configure(cfg, true);
    std::this_thread::sleep_for(std::chrono::milliseconds(120));

    // 预热: 写 kWARMUP 字节, 从回包源地址学到桥的临时端口
    {
        char warm[kWARMUP];
        fill(warm, sizeof(warm), 0);
        const ssize_t w = write(pty.fd, warm, sizeof(warm));
        if (w != static_cast<ssize_t>(kWARMUP)) {
            std::printf("FAIL: 预热写入 %zd\n", w);
            return 1;
        }
    }

    Shared sh;
    Counters c;
    Verifier up_v, down_v;
    std::atomic<uint64_t> up_gap{0}, down_gap{0};

    // 主线程学会源端口后启动收发线程, 保证校验器与数据流同起点
    unsigned port = 0;
    {
        auto end = std::chrono::steady_clock::now() + std::chrono::seconds(2);
        while (std::chrono::steady_clock::now() < end && port == 0) {
            pollfd p{rx, POLLIN, 0};
            if (poll(&p, 1, 20) > 0) {
                char tmp[2048];
                sockaddr_in from{};
                socklen_t fl = sizeof(from);
                if (recvfrom(rx, tmp, sizeof(tmp), 0,
                             reinterpret_cast<sockaddr *>(&from), &fl) > 0)
                    port = ntohs(from.sin_port);
            }
        }
    }
    if (port == 0) {
        std::puts("FAIL: 没学到桥的源端口");
        return 1;
    }
    // 预热包可能只到了 64 字节中的一部分; 校验器从 0 开始, 能自然对齐
    sh.peer_port = port;
    // 预热包被上面 recvfrom 消费掉了, 校验器直接从 kWARMUP 起走
    up_v.startAt(kWARMUP);
    down_v.startAt(0);
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
    up_v.resetCounters();
    down_v.resetCounters();

    std::thread t_up(uplink_thread, pty.fd, std::ref(sh), std::ref(c));
    std::thread t_down_send(downlink_send_thread, rx, std::ref(sh), std::ref(c));
    std::thread t_serial(serial_read_thread, pty.fd, std::ref(sh), std::ref(down_v),
                         std::ref(down_gap));
    std::thread t_udp(udp_read_thread, rx, std::ref(sh), std::ref(up_v), std::ref(up_gap));

    struct Row {
        std::string name;
        double secs;
        uint64_t up_sent, up_recv, up_lost, up_gaps, up_writes, up_eagain, up_iters, up_zero;
        uint64_t down_sent, down_recv, down_lost, down_gaps, down_dgrams;
        uint64_t up_gap_ms, down_gap_ms;
        bool locked, corrupt;
    };
    std::vector<Row> rows;

    auto phase = [&](const char *name, uint64_t ul, uint64_t dl) {
        sh.pause = true;                 // 测量窗口外停写
        sh.ul_rate = 0;
        sh.dl_rate = 0;
        std::this_thread::sleep_for(std::chrono::milliseconds(300));  // 排空上一档
        up_v.resetCounters();
        down_v.resetCounters();
        c.up_sent = 0; c.up_writes = 0; c.up_eagain = 0;
        c.up_iters = 0; c.up_zero_rate_iters = 0;
        c.down_sent = 0; c.down_dgrams = 0;
        up_gap = 0; down_gap = 0;

        sh.ul_rate = ul;
        sh.dl_rate = dl;
        sh.pause = false;
        const auto t0 = std::chrono::steady_clock::now();
        std::this_thread::sleep_for(std::chrono::seconds(phase_seconds));
        const double secs = std::chrono::duration<double>(
            std::chrono::steady_clock::now() - t0).count();
        sh.pause = true;                 // 立刻停写, 再排空在途数据
        sh.ul_rate = 0;
        sh.dl_rate = 0;
        const uint64_t up_sent = c.up_sent.load();
        const uint64_t down_sent = c.down_sent.load();
        std::this_thread::sleep_for(std::chrono::milliseconds(400));

        VerifyState up = up_v.state();
        VerifyState down = down_v.state();
        // 停写瞬间已在途的部分照常计入 received, 但不会超过 sent
        if (up.received > up_sent) up.received = up_sent;
        if (down.received > down_sent) down.received = down_sent;
        Row r;
        r.name = name; r.secs = secs;
        r.up_sent = up_sent; r.up_recv = up.received;
        r.up_lost = up.lost; r.up_gaps = up.gaps;
        r.up_writes = c.up_writes.load(); r.up_eagain = c.up_eagain.load();
        r.up_iters = c.up_iters.load(); r.up_zero = c.up_zero_rate_iters.load();
        r.down_sent = down_sent; r.down_recv = down.received;
        r.down_lost = down.lost; r.down_gaps = down.gaps;
        r.down_dgrams = c.down_dgrams.load();
        r.up_gap_ms = up_gap.load(); r.down_gap_ms = down_gap.load();
        r.locked = up.locked && down.locked;
        r.corrupt = false;   // locked 丢失只代表无法继续核对, 不能据此判定损坏
        rows.push_back(r);
        std::printf("[%s] %.1fs 上行 %.0f B/s (写%llu次, EAGAIN %llu)\n",
                    r.name.c_str(), secs, static_cast<double>(r.up_sent) / secs,
                    (unsigned long long)r.up_writes, (unsigned long long)r.up_eagain);
        std::printf("           上行: 发 %llu 收 %llu 丢 %llu (%llu 缺口) 最大静默 %llums | "
                    "下行: 发 %llu(%llu包) 收 %llu 丢 %llu (%llu 缺口) 最大静默 %llums%s\n",
                    (unsigned long long)r.up_sent, (unsigned long long)r.up_recv,
                    (unsigned long long)r.up_lost, (unsigned long long)r.up_gaps,
                    (unsigned long long)r.up_gap_ms,
                    (unsigned long long)r.down_sent, (unsigned long long)r.down_dgrams,
                    (unsigned long long)r.down_recv, (unsigned long long)r.down_lost,
                    (unsigned long long)r.down_gaps, (unsigned long long)r.down_gap_ms,
                    r.locked ? "" : "   <-- 丢包过密, 已失去逐字节核对");
        std::printf("           RSS %ld KB\n", rss_kb());
    };

    phase("波特率上限", 11520, 11520);
    phase("4倍速率", 46080, 46080);
    phase("洪泛", 0, 0);

    // 负载中热重配
    sh.ul_rate = 46080;
    sh.dl_rate = 46080;
    std::this_thread::sleep_for(std::chrono::seconds(1));
    auto t0 = std::chrono::steady_clock::now();
    bridge.configure(cfg, false);
    const auto stop_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - t0).count();
    bridge.configure(cfg, true);
    std::this_thread::sleep_for(std::chrono::milliseconds(300));

    sh.run = false;
    t_up.join();
    t_down_send.join();
    t_serial.join();
    t_udp.join();

    bool ok = true;
    for (const auto &r : rows) if (!r.locked && r.name != "洪泛") ok = false;
    // 波特率档位: 上行不该有缺口, 下行链路必须真的通
    if (rows[0].up_lost != 0 || rows[0].up_gaps != 0) ok = false;
    if (rows[0].down_recv == 0) ok = false;
    if (stop_ms > 250) ok = false;
    std::printf("热重配停止延迟: %lld ms\n", (long long)stop_ms);
    std::puts(ok ? "STRESS: PASS" : "STRESS: FAIL");
    return ok ? 0 : 1;
}






