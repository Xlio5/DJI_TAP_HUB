#pragma once

#include <cstdint>
#include <string>

class RcStatusLed {
public:
    bool update(bool data_fresh, int64_t now_us);
    static int active_low_value(bool lit) { return lit ? 0 : 1; }

private:
    bool initialized_ = false;
    bool fast_ = false;
    int64_t epoch_us_ = 0;
};

class SysfsGpioLed {
public:
    explicit SysfsGpioLed(int gpio = 194,
                          std::string root = "/sys/class/gpio");
    ~SysfsGpioLed();

    bool initialize();
    bool write_lit(bool lit);
    void shutdown();

private:
    bool write_file(const std::string &path, const std::string &value) const;
    std::string gpio_path() const;

    int gpio_;
    std::string root_;
    bool ready_ = false;
    int last_value_ = -1;
};

class GpioCdevLed {
public:
    explicit GpioCdevLed(unsigned int line_offset = 194,
                         std::string chip_path = "/dev/gpiochip0",
                         bool active_low = true);
    ~GpioCdevLed();

    bool initialize();
    bool write_lit(bool lit);
    void shutdown();

private:
    unsigned int line_offset_;
    bool active_low_;
    std::string chip_path_;
    int line_fd_ = -1;
    int last_value_ = -1;
};
