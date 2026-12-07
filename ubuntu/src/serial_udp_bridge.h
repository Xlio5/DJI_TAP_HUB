#pragma once

#include <array>
#include <atomic>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>

struct SerialUdpConfig {
    bool enabled = false;
    int baud = 115200;
    std::string host = "10.0.0.2";
    int port = 14550;
};

// 运行态快照: 现场排查"串口到底有没有字节进来"用, 由 dji_rc 定期写状态文件
struct SerialUdpStats {
    bool serial_open = false;          // 串口当前是否已打开
    int last_errno = 0;                // 最近一次打开/配置失败的错误码
    unsigned long long opens = 0;      // 串口成功打开次数(含重连)
    unsigned long long serial_rx = 0;  // 串口收到的字节数(上行源)
    unsigned long long serial_tx = 0;  // 写进串口的字节数(下行)
    unsigned long long udp_tx = 0;     // 发到 UDP 的字节数
    unsigned long long udp_rx = 0;     // 从 UDP 收到的字节数
    unsigned long long udp_errors = 0; // 清掉的 UDP 异步错误次数(如 ICMP 不可达)
    std::string sample_hex;            // 每次重连后收到的第一段原始字节(十六进制)
};

// 双向透传: UART <-> UDP, 默认绑定 tun_hub 出口. host 必须是数字 IPv4 (不做阻塞 DNS).
// interface 为空串表示不绑定网卡, 仅用于主机/CI 测试: 绑定的网卡收不到本机回环回包,
// 生产路径 (dji_rc) 固定传 tun_hub, 绑定失败仍然重试且不回退其他接口。
// configure() serializes callers; destruction requires callers to have stopped.
class SerialUdpBridge {
public:
    explicit SerialUdpBridge(std::string device = "/dev/ttyS2",
                             std::string interface = "tun_hub");
    ~SerialUdpBridge();
    void configure(const SerialUdpConfig &config, bool active);
    // 线程安全快照, 供状态上报使用
    SerialUdpStats stats() const;
    SerialUdpBridge(const SerialUdpBridge &) = delete;
    SerialUdpBridge &operator=(const SerialUdpBridge &) = delete;

private:
    void stop();
    void run(SerialUdpConfig config);
    bool retry();

    const std::string device_;
    const std::string interface_;
    std::mutex configure_mutex_;
    std::mutex wait_mutex_;
    std::condition_variable wake_;
    std::atomic<bool> stopping_{true};
    std::thread worker_;
    SerialUdpConfig config_;
    bool active_ = false;
    bool configured_ = false;

    // 统计: 只增不改, 供 stats() 读取
    std::atomic<bool> st_open_{false};
    std::atomic<int> st_errno_{0};
    std::atomic<unsigned long long> st_opens_{0};
    std::atomic<unsigned long long> st_serial_rx_{0};
    std::atomic<unsigned long long> st_serial_tx_{0};
    std::atomic<unsigned long long> st_udp_tx_{0};
    std::atomic<unsigned long long> st_udp_rx_{0};
    std::atomic<unsigned long long> st_udp_err_{0};
    mutable std::mutex sample_mutex_;
    std::array<unsigned char, 32> sample_{};
    std::size_t sample_len_ = 0;
    bool sample_pending_ = false;   // 本次打开后还没采样
};
