# PG2 遥控状态 LED 设计

## 目标

使用 V3s 的 PG2 指示 DJI 遥控数据状态。PG2 为低电平点亮：串口或 V3s ADB 任一来源存在新鲜、可解析的遥控数据时快闪，否则慢闪。

## 状态判定

- `serialActive == true`：921600 或 115200 串口存在未超时的有效 DJI 数据。
- `adbFresh == true`：V3s ADB 融合状态存在且未超过现有 ADB 新鲜度阈值。
- `serialActive || adbFresh`：进入快闪状态。
- 其他情况，包括仅有 Android App RCM1 回传：进入慢闪状态。

状态判定复用 `dji_rc` 主循环已有的新鲜度结果，不在串口或 ADB 采集线程中重复判断。

## 闪烁规则

- 快闪：亮 100ms、灭 100ms，即 5Hz。
- 慢闪：亮 500ms、灭 500ms，即 1Hz。
- 切换快慢模式时立即重新开始周期并点亮，便于观察状态变化。
- 程序退出时关闭 LED。

## GPIO 控制

- PG2 对应 `gpiochip0` 的 line offset 194。
- 目标内核未提供 `/sys/class/gpio`，使用 Linux GPIO character-device ABI v2 控制 `/dev/gpiochip0`。
- 原设备树错误启用了未接卡的 `mmc1`，占用 PG0-PG5；部署时必须将 `mmc@1c10000` 设为 `disabled`，释放 PG2。
- 低电平 `0` 表示 LED 亮，高电平 `1` 表示 LED 灭。
- 初始化或写入失败只限频记录错误，不退出 `dji_rc`，不影响遥控采集和输出。

## 代码结构

- 独立、无硬件依赖的闪烁状态机负责根据时间和数据有效性计算 LED 亮灭。
- GPIO 封装负责 line request、物理电平写入和退出清理。
- `dji_rc` 主循环以非阻塞方式调用更新函数，不增加休眠、不新增控制线程。

## 验证

- 单元测试覆盖快闪、慢闪、模式切换和低有效电平映射。
- Linux 主机构建和全部 CTest 必须通过。
- 目标机部署后通过 debugfs 确认 `dji_rc_status_led` 持有 PG2，并分别验证无数据慢闪、串口有效快闪、ADB 有效快闪。
