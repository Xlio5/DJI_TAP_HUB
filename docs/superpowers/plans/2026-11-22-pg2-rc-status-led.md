# PG2 RC Status LED Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 V3s PG2 上提供低有效遥控状态灯，串口或 ADB DJI 数据有效时 5Hz 快闪，否则 1Hz 慢闪。

**Architecture:** 新建无硬件依赖的 `RcStatusLed` 状态机，以微秒时间和布尔数据有效性计算目标电平；GPIO cdev v2 封装负责 PG2 初始化与写入。`dji_rc` 主循环复用 `serialActive`、`adbFresh`，每拍非阻塞更新 LED。设备树禁用未使用但占用 PG2 的 mmc1。

**Tech Stack:** C++17、Linux GPIO cdev ABI v2、CMake/CTest、V3s Buildroot。

---

### Task 1: 以测试定义闪烁状态机

**Files:**
- Create: `ubuntu/tests/rc_status_led_test.cpp`
- Create: `ubuntu/src/rc_status_led.h`
- Create: `ubuntu/src/rc_status_led.cpp`
- Modify: `ubuntu/CMakeLists.txt`

- [ ] **Step 1: 编写失败测试**

测试必须断言慢闪在 0/499ms 点亮、500/999ms 熄灭、1000ms 再点亮；快闪在 0/99ms 点亮、100/199ms 熄灭；模式切换立即重新点亮；低有效映射为亮=`0`、灭=`1`。

- [ ] **Step 2: 运行测试并确认失败**

```sh
cmake -S ubuntu -B build/linux
cmake --build build/linux --target rc_status_led_test
```

预期：目标或 `RcStatusLed` 尚不存在，构建失败。

- [ ] **Step 3: 实现最小状态机**

```cpp
class RcStatusLed {
public:
    bool update(bool data_fresh, int64_t now_us);
    static int active_low_value(bool lit) { return lit ? 0 : 1; }
private:
    bool initialized_ = false;
    bool fast_ = false;
    int64_t epoch_us_ = 0;
};
```

`update()` 在首次调用或模式变化时重置 `epoch_us_`，以快闪半周期 `100000us`、慢闪半周期 `500000us` 计算亮灭。

- [ ] **Step 4: 注册并运行 CTest**

```sh
cmake --build build/linux --target rc_status_led_test
ctest --test-dir build/linux -R rc_status_led_test --output-on-failure
```

预期：1/1 通过。

### Task 2: 实现 PG2 GPIO 输出

**Files:**
- Modify: `ubuntu/src/rc_status_led.h`
- Modify: `ubuntu/src/rc_status_led.cpp`
- Modify: `ubuntu/tests/rc_status_led_test.cpp`

- [ ] **Step 1: 增加可注入 sysfs 根目录测试**

测试临时目录中的 `export`、`gpio194/direction`、`gpio194/value`，验证初始化写 `out`、低有效电平写入以及 `shutdown()` 写 `1` 关闭 LED。

- [ ] **Step 2: 实现 `SysfsGpioLed`**

```cpp
class SysfsGpioLed {
public:
    explicit SysfsGpioLed(int gpio = 194,
                          std::string root = "/sys/class/gpio");
    bool initialize();
    bool write_lit(bool lit);
    void shutdown();
private:
    int gpio_;
    std::string root_;
    bool ready_ = false;
    int last_value_ = -1;
};
```

初始化先尝试导出，再等待节点短暂出现，配置方向为 `out`；重复电平不写文件。失败返回 `false`，不终止进程。

- [ ] **Step 3: 运行单元测试**

```sh
cmake --build build/linux --target rc_status_led_test
ctest --test-dir build/linux -R rc_status_led_test --output-on-failure
```

预期：全部通过。

### Task 3: 接入 dji_rc 主循环

**Files:**
- Modify: `ubuntu/src/dji_rc.cpp`
- Modify: `ubuntu/CMakeLists.txt`

- [ ] **Step 1: 链接 LED 模块**

将 `src/rc_status_led.cpp` 加入 `dji_rc` 源文件，并包含 `rc_status_led.h`。

- [ ] **Step 2: 初始化并更新**

在进入主循环前创建并初始化 `SysfsGpioLed` 与 `RcStatusLed`。每次主循环计算完 `serialActive`、`adbFresh` 后执行：

```cpp
const bool led_lit = status_led.update(serialActive || adbFresh, n);
gpio_led.write_lit(led_lit);
```

初始化失败仅打印一次错误；退出清理阶段调用 `gpio_led.shutdown()`。

- [ ] **Step 3: 全量构建与测试**

```sh
./scripts/build-linux.sh
```

预期：`dji_rc` 构建成功，全部 CTest 通过。

### Task 4: 提交、部署和读回验证

**Files:**
- Modify: 本轮实现文件

- [ ] **Step 1: 提交实现**

```sh
git add ubuntu/CMakeLists.txt ubuntu/src/rc_status_led.* \
  ubuntu/src/dji_rc.cpp ubuntu/tests/rc_status_led_test.cpp
git commit -m "feat(ubuntu): 添加 PG2 遥控状态灯"
```

- [ ] **Step 2: 禁用空闲 mmc1 并构建带版本和时间戳的 V3s 产物**

将运行中 DTB 的 `/soc/mmc@1c10000/status` 改为 `disabled`，释放 PG2。沿用项目现有 V3s 交叉编译与发布流程，产物和 manifest 遵循 `{artifact}_{version}_{YYYYMMDD_HHMMSS}` 命名规则。

- [ ] **Step 3: 目标机读回**

部署后读取 debugfs GPIO 状态，确认 PG2 由 `dji_rc_status_led` 持有；观察无数据 1Hz、串口有效 5Hz、ADB 有效 5Hz，并核对 `dji_rc` 主链路仍持续输出。
