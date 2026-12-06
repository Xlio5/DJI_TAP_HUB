#pragma once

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
};
