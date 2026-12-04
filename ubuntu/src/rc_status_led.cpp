#include "rc_status_led.h"

#include <cerrno>
#include <fcntl.h>
#include <linux/ioctl.h>
#include <linux/types.h>
#include <sys/stat.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <cstring>
#include <utility>

namespace {

constexpr int64_t kFastHalfPeriodUs = 100'000;
constexpr int64_t kSlowHalfPeriodUs = 500'000;

// 交叉工具链的 linux/gpio.h 仍是 ABI v1，这里保留所需的 ABI v2
// UAPI 定义，结构布局与 Linux include/uapi/linux/gpio.h 一致。
constexpr unsigned int kGpioMaxNameSize = 32;
constexpr unsigned int kGpioV2LinesMax = 64;
constexpr unsigned int kGpioV2LineNumAttrsMax = 10;
constexpr uint64_t kGpioV2LineFlagOutput = 1ULL << 3;
constexpr uint32_t kGpioV2LineAttrIdOutputValues = 2;

struct GpioV2LineValues {
    uint64_t bits __attribute__((aligned(8)));
    uint64_t mask __attribute__((aligned(8)));
};

struct GpioV2LineAttribute {
    uint32_t id;
    uint32_t padding;
    union {
        uint64_t flags __attribute__((aligned(8)));
        uint64_t values __attribute__((aligned(8)));
        uint32_t debounce_period_us;
    };
};

struct GpioV2LineConfigAttribute {
    GpioV2LineAttribute attr;
    uint64_t mask __attribute__((aligned(8)));
};

struct GpioV2LineConfig {
    uint64_t flags __attribute__((aligned(8)));
    uint32_t num_attrs;
    uint32_t padding[5];
    GpioV2LineConfigAttribute attrs[kGpioV2LineNumAttrsMax];
};

struct GpioV2LineRequest {
    uint32_t offsets[kGpioV2LinesMax];
    char consumer[kGpioMaxNameSize];
    GpioV2LineConfig config;
    uint32_t num_lines;
    uint32_t event_buffer_size;
    uint32_t padding[5];
    int32_t fd;
};

#define GPIO_V2_GET_LINE_IOCTL_LOCAL \
    _IOWR(0xB4, 0x07, struct GpioV2LineRequest)
#define GPIO_V2_LINE_SET_VALUES_IOCTL_LOCAL \
    _IOWR(0xB4, 0x0F, struct GpioV2LineValues)

}  // namespace

bool RcStatusLed::update(bool data_fresh, int64_t now_us)
{
    if (!initialized_ || fast_ != data_fresh) {
        initialized_ = true;
        fast_ = data_fresh;
        epoch_us_ = now_us;
    }

    const int64_t elapsed_us = now_us >= epoch_us_ ? now_us - epoch_us_ : 0;
    const int64_t half_period_us = fast_ ? kFastHalfPeriodUs : kSlowHalfPeriodUs;
    return (elapsed_us / half_period_us) % 2 == 0;
}

SysfsGpioLed::SysfsGpioLed(int gpio, std::string root)
    : gpio_(gpio), root_(std::move(root))
{
}

SysfsGpioLed::~SysfsGpioLed()
{
    shutdown();
}

bool SysfsGpioLed::write_file(const std::string &path,
                              const std::string &value) const
{
    const int fd = ::open(path.c_str(), O_WRONLY | O_CLOEXEC);
    if (fd < 0) return false;
    const ssize_t written = ::write(fd, value.data(), value.size());
    const int saved_errno = errno;
    ::close(fd);
    errno = saved_errno;
    return written == static_cast<ssize_t>(value.size());
}

std::string SysfsGpioLed::gpio_path() const
{
    return root_ + "/gpio" + std::to_string(gpio_);
}

bool SysfsGpioLed::initialize()
{
    const std::string path = gpio_path();
    struct stat st = {};
    if (::stat(path.c_str(), &st) != 0) {
        if (!write_file(root_ + "/export", std::to_string(gpio_))) return false;
        for (int attempt = 0; attempt < 20; ++attempt) {
            if (::stat(path.c_str(), &st) == 0) break;
            ::usleep(10'000);
        }
        if (::stat(path.c_str(), &st) != 0) return false;
    }

    if (!write_file(path + "/direction", "out")) return false;
    ready_ = true;
    last_value_ = -1;
    if (!write_lit(false)) {
        ready_ = false;
        return false;
    }
    return true;
}

bool SysfsGpioLed::write_lit(bool lit)
{
    if (!ready_) return false;
    const int value = RcStatusLed::active_low_value(lit);
    if (value == last_value_) return true;
    if (!write_file(gpio_path() + "/value", value == 0 ? "0" : "1")) return false;
    last_value_ = value;
    return true;
}

void SysfsGpioLed::shutdown()
{
    if (!ready_) return;
    write_lit(false);
    ready_ = false;
}

GpioCdevLed::GpioCdevLed(unsigned int line_offset, std::string chip_path, bool active_low)
    : line_offset_(line_offset), active_low_(active_low), chip_path_(std::move(chip_path))
{
}

GpioCdevLed::~GpioCdevLed()
{
    shutdown();
}

bool GpioCdevLed::initialize()
{
    shutdown();
    const int chip_fd = ::open(chip_path_.c_str(), O_RDONLY | O_CLOEXEC);
    if (chip_fd < 0) return false;

    GpioV2LineRequest request = {};
    request.offsets[0] = line_offset_;
    std::strncpy(request.consumer, active_low_ ? "dji_rc_status_led" : "PWR_EN",
                 sizeof(request.consumer) - 1);
    request.config.flags = kGpioV2LineFlagOutput;
    request.config.num_attrs = 1;
    request.config.attrs[0].attr.id = kGpioV2LineAttrIdOutputValues;
    request.config.attrs[0].attr.values = active_low_ ? 1 : 0;
    request.config.attrs[0].mask = 1;
    request.num_lines = 1;

    const int rc = ::ioctl(chip_fd, GPIO_V2_GET_LINE_IOCTL_LOCAL, &request);
    const int saved_errno = errno;
    ::close(chip_fd);
    errno = saved_errno;
    if (rc < 0 || request.fd < 0) return false;

    line_fd_ = request.fd;
    last_value_ = active_low_ ? 1 : 0;
    return true;
}

bool GpioCdevLed::write_lit(bool lit)
{
    if (line_fd_ < 0) return false;
    const int value = active_low_ ? RcStatusLed::active_low_value(lit) : (lit ? 1 : 0);
    if (value == last_value_) return true;

    GpioV2LineValues values = {};
    values.mask = 1;
    values.bits = value == 0 ? 0 : 1;
    if (::ioctl(line_fd_, GPIO_V2_LINE_SET_VALUES_IOCTL_LOCAL, &values) < 0) {
        return false;
    }
    last_value_ = value;
    return true;
}

void GpioCdevLed::shutdown()
{
    if (line_fd_ < 0) return;
    write_lit(false);
    ::close(line_fd_);
    line_fd_ = -1;
    last_value_ = -1;
}
