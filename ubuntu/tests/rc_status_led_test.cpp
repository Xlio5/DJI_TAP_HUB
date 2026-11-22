#include "rc_status_led.h"

#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>

namespace {

int failures = 0;

void expect(bool actual, bool expected, const char *message)
{
    if (actual != expected) {
        std::cerr << "FAIL: " << message << ": expected " << expected
                  << ", got " << actual << "\n";
        failures++;
    }
}

void expectText(const std::filesystem::path &path, const std::string &expected,
                const char *message)
{
    std::ifstream input(path);
    std::string actual;
    std::getline(input, actual);
    if (actual != expected) {
        std::cerr << "FAIL: " << message << ": expected '" << expected
                  << "', got '" << actual << "'\n";
        failures++;
    }
}

}  // namespace

int main()
{
    RcStatusLed slow;
    expect(slow.update(false, 0), true, "slow starts lit");
    expect(slow.update(false, 499'999), true, "slow remains lit before 500ms");
    expect(slow.update(false, 500'000), false, "slow turns off at 500ms");
    expect(slow.update(false, 999'999), false, "slow remains off before 1000ms");
    expect(slow.update(false, 1'000'000), true, "slow turns on at 1000ms");

    RcStatusLed fast;
    expect(fast.update(true, 2'000'000), true, "fast starts lit");
    expect(fast.update(true, 2'099'999), true, "fast remains lit before 100ms");
    expect(fast.update(true, 2'100'000), false, "fast turns off at 100ms");
    expect(fast.update(true, 2'199'999), false, "fast remains off before 200ms");
    expect(fast.update(true, 2'200'000), true, "fast turns on at 200ms");

    expect(fast.update(false, 2'250'000), true, "mode change restarts lit");
    expect(fast.update(false, 2'749'999), true, "new slow phase remains lit");
    expect(fast.update(false, 2'750'000), false, "new slow phase turns off");

    expect(RcStatusLed::active_low_value(true), 0, "lit maps to low");
    expect(RcStatusLed::active_low_value(false), 1, "off maps to high");

    const std::filesystem::path root =
        std::filesystem::temp_directory_path() / "rc_status_led_test";
    std::filesystem::remove_all(root);
    std::filesystem::create_directories(root / "gpio194");
    std::ofstream(root / "export").close();
    std::ofstream(root / "gpio194" / "direction").close();
    std::ofstream(root / "gpio194" / "value").close();

    SysfsGpioLed gpio(194, root.string());
    expect(gpio.initialize(), true, "existing gpio initializes");
    expectText(root / "gpio194" / "direction", "out", "direction is output");
    expect(gpio.write_lit(true), true, "write lit succeeds");
    expectText(root / "gpio194" / "value", "0", "lit writes low");
    expect(gpio.write_lit(false), true, "write off succeeds");
    expectText(root / "gpio194" / "value", "1", "off writes high");
    gpio.shutdown();
    expectText(root / "gpio194" / "value", "1", "shutdown leaves LED off");

    const std::filesystem::path unexported = root / "unexported";
    std::filesystem::create_directories(unexported);
    std::ofstream(unexported / "export").close();
    SysfsGpioLed awaiting_export(194, unexported.string());
    expect(awaiting_export.initialize(), false,
           "missing gpio node times out cleanly after export");
    expectText(unexported / "export", "194", "export requests gpio194");

    SysfsGpioLed missing(194, (root / "missing").string());
    expect(missing.initialize(), false, "missing sysfs root degrades cleanly");

    GpioCdevLed cdev(194, (root / "gpiochip0").string());
    std::ofstream(root / "gpiochip0").close();
    expect(cdev.initialize(), false,
           "regular file is rejected as a GPIO character device");
    expect(cdev.write_lit(true), false,
           "uninitialized character device rejects writes");
    cdev.shutdown();
    std::filesystem::remove_all(root);
    return failures == 0 ? 0 : 1;
}
