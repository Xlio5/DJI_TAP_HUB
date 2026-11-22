#include "rc_status_led.h"

#include <cerrno>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>

namespace {

constexpr int64_t kFastHalfPeriodUs = 100'000;
constexpr int64_t kSlowHalfPeriodUs = 500'000;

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
