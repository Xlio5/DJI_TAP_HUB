# TUN_NAT_HUB 集成 RC Guard 设计

日期：2026-11-28

## 目标

把既有 RC Guard 的射频控制、DJI 公网阻断、电源遥测和无障碍悬浮显示集成到现有 `com.tunnathub.app` APK。射频与网络的期望状态由应用保存；设备开机后立即应用，并在约 60 秒、180 秒再次读取最新设置后幂等重试。

## 边界与安全默认值

- 首次安装时“关闭射频”和“阻断 DJI 公网”都默认为关闭，避免升级后意外中断链路。
- 两个危险开关互相独立，界面采用“修改期望值 → 保存并应用”，不因切换控件立刻操作硬件。
- 界面必须同时展示“期望状态”“实际观察状态”“最近执行结果”，不能用命令退出码冒充成功。
- 射频关闭针对 RC701 上的 `soc:dji_devices` 与 GPIO353；不能据此宣称其他无线模块或真实射频发射已关闭。
- 网络规则只管理 RC Guard 自有链和跳转，不执行全局防火墙清空。
- 电源读取、悬浮显示、射频控制、网络控制独立失败；一个模块失败不阻断其他模块。

## 集成方式

采用单 APK、独立 `guard` 包。保留来源项目经过测试的 Java 核心逻辑，改包名并做最小适配；使用 Kotlin/Compose 提供设置与状态界面。这样既减少射频和防火墙逻辑迁移偏差，也避免把危险操作塞进现有 VPN 服务。

现有 `BootReceiver` 是唯一公开的开机入口。它在处理 VPN 自启的同时调用 Guard 调度器；Guard 使用自己的前台服务串行执行，并用仅限本应用的显式广播接收器处理两次重试。每次执行都重新读取 `SharedPreferences`，因此用户在 60 秒内改动设置后，后续重试不会恢复旧值。

## 模块结构

| 模块 | 责任 |
|---|---|
| `guard/settings` | 保存射频、网络期望状态及结构化最近结果；危险项默认关闭 |
| `guard/privilege` | 探测并使用既有 root 命令通道；返回 stdout、stderr、退出码和失败阶段 |
| `guard/radio` | GPIO353/驱动解绑与恢复，读取最终状态并判断幂等成功 |
| `guard/network` | 枚举 `com.dji.*` UID，生成 IPv4/IPv6 规则，只清理自有新旧链 |
| `guard/power` | 读取 `aprimary-bat`，转换单位并保留电流/功率符号 |
| `guard/overlay` | 无障碍悬浮层，每秒刷新，不抢触摸与焦点 |
| `guard/runtime` | 串行应用、前台服务、开机调度、60/180 秒重试和状态聚合 |
| `guard/ui` | Compose 配置页，显示期望/实测状态、执行详情和无障碍入口 |

## 执行链路

```text
BOOT_COMPLETED
  └─ BootReceiver
      ├─ 保留现有 USB/VPN 自启
      └─ GuardScheduler
          ├─ 立即 startForegroundService(trigger=boot)
          ├─ +60s 发送应用内显式重试广播
          └─ +180s 发送应用内显式重试广播

GuardService（单线程）
  └─ 每次重新读取 GuardPreferences
      ├─ RadioController.apply(desiredRadioDisabled)
      ├─ DjiUidResolver.resolve() → NetworkController.apply(desiredNetworkBlocked)
      └─ 写入分模块结果、实测状态、触发来源和时间
```

重试使用 `AlarmManager.setAndAllowWhileIdle()`，不申请精确闹钟权限。60 秒和 180 秒是目标延时，系统省电策略允许小幅延后。两个 `PendingIntent` 使用不同 request code，且都是显式、不可变、限定当前包。

## 射频控制

关闭顺序：解绑 `/sys/bus/platform/drivers/dji-devices/soc:dji_devices`，导出 GPIO353，设置输出并拉低。恢复顺序：拉高、取消导出、重新绑定驱动。沿用来源实现的 `toybox dd` 写入方式，以适配目标固件的 sysfs 行为。

每次操作后读取 GPIO 与驱动绑定状态。重复关闭、重复恢复即使命令出现“已导出/已解绑”等错误，只要最终观察状态达到目标仍判定为幂等成功。特权通道未就绪时不执行半套命令，并在界面明确显示失败阶段。

## 网络控制

动态枚举安装包中 `com.dji.*` 的实际 UID，并与 UID0、UID1000 合并、排序、去重。IPv4 使用 `RCGUARD_DJI4`，IPv6 使用 `RCGUARD_DJI6`；迁移时同时识别旧链 `RCGUARD_OUT`、`RCGUARD6_OUT`。

规则先放行回环、私网、链路本地和组播范围，再拒绝公网；UID0 保留 TCP/UDP 53 端口例外。关闭阻断时只撤销本应用拥有的跳转和链。界面提示 UID0/1000 是共享身份，可能影响非 DJI 系统功能，并展示本次实际 UID 集合。

## 电源与悬浮层

读取 `/sys/class/power_supply/aprimary-bat/` 下的 `capacity`、`status`、`voltage_now`、`current_now`、`temp`。电压、电流按 1,000,000 换算，温度按 10 换算，功率使用已换算的浮点值相乘，保留正负号。单字段读取失败显示不可用，不伪造为零。

悬浮层使用 `TYPE_ACCESSIBILITY_OVERLAY`，顶部右对齐、高 48dp、右侧偏移 168dp，10sp 等宽粗体白字；窗口不可触摸、不可聚焦。应用只提供跳转无障碍设置的入口，不能静默启用服务。

## UI

在现有“配置”页增加“RC Guard”卡片，不新增顶层 Tab。卡片包含：

- 射频期望开关、网络期望开关和“保存并应用”按钮；
- root 通道状态、射频实测状态、IPv4/IPv6 规则状态和本次 UID 列表；
- 最近触发来源、时间、射频结果、网络结果；
- 当前电量、电压、电流、功率、温度；
- 无障碍悬浮层状态和“打开无障碍设置”按钮。

执行期间禁用重复提交；完成后主动刷新。状态文本可复制，方便现场通过 ADB 或截图排障。

## 验收与恢复

单元测试覆盖规则生成、自有跳转解析、UID 去重、命令注入防护、射频幂等判定、电源单位与缺失字段、悬浮层参数、开机调度和默认关闭。设备验收依次执行只读探测、射频关闭/恢复、网络阻断/清理、电源对照、悬浮层、冷启动与两次重试。

卸载前必须在应用中把两个期望状态关闭并“保存并应用”，确认驱动恢复且自有防火墙链消失。若应用不可用，恢复仅针对 GPIO/驱动和 `RCGUARD_*` 自有链，禁止全局 flush。
