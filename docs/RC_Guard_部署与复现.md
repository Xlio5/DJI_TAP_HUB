# RC Guard 集成版：部署、复现与恢复

整理日期：2026-12-03。应用包名 `com.tunnathub.app`，本次 APK 为 `1.6.99 / 129`，源码提交 `7511dd8` 包含状态栏温度。

## 1. 适用范围与前置条件

已验证设备为 RC701 / Android 11。仅凭型号相同不能推断所有固件均支持相同的 `dji_wlm` 通道。部署脚本会打印 `ro.build.display.id`，应与现场记录一起保存。

需要 Windows PowerShell 5.1 或 PowerShell 7、可用的 Android platform-tools、已授权 USB 调试，以及构建好的本项目 debug APK。脚本用 `run-as` 验证应用私有数据，因此不适用于禁止 `run-as` 的 release 包。

`wlm_evil.json` 是目标固件对应的既有研究环境输入，当前仓库不包含该文件。必须使用已验证参考项目中的版本，例如 `C:\my_project\dji_rc\wlm_evil.json`。缺失该文件时，APK 安装不能自动补齐特权能力。部署会设置 `wlm_product.cfg.json` 并重启 `dji_wlm`，应在地面、无关键控制任务时执行。

射频关闭仅表示 GPIO353 和 `soc:dji_devices` 达到软件观察状态，不等于测量了实际电磁发射。公网规则包含 UID0/1000，会影响同 UID 的系统功能；局域网和 UID0 TCP/UDP 53 DNS 有明确例外。

## 2. 文件与链路

```text
Android BOOT_COMPLETED → BootReceiver → GuardService
    ├─ 立即应用保存设置
    ├─ 约 60 秒重读设置后重试
    └─ 约 180 秒重读设置后重试

RootChannelTransport → rcmd → rloop3（dji_wlm root 上下文）→ rout
    ├─ rcguard_radio.sh enable / disable / status
    └─ iptables / ip6tables：仅维护 RCGUARD 自有规则

PowerOverlayAccessibilityService → aprimary-bat sysfs → 电压/电流/功率/温度
```

| 本地文件 | 设备位置 | 用途 |
|---|---|---|
| 外部参考 `wlm_evil.json` | `/data/local/tmp/wlm_evil.json` | 已验证固件的通道启动输入 |
| `android/device/dispatch.sh` | `/data/local/tmp/dispatch.sh` | 按新应用实际 UID 建立私有通道并启动循环 |
| `android/device/rloop3` | `/data/local/tmp/rloop3` | root 命令循环 |
| `android/device/rcguard_radio.sh` | `/data/local/tmp/rcguard_radio.sh` | 固定射频控制操作 |
| 系统 `/system/bin/toybox` 的副本 | `/mnt/dji_persist/.sup/toybox` | sysfs 兼容写入工具，root:root 4755 |
| 动态创建 | `/data/local/tmp/rcmd`、`rout` | 应用实际 UID 所有，0600 |

## 3. 构建与一键部署

以下命令在项目根目录执行。把示例序列号替换为 `adb devices -l` 中的真实值。

```powershell
adb devices -l
Push-Location android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
Pop-Location

powershell -ExecutionPolicy Bypass -File .\android\device\deploy-rcguard.ps1 `
  -Serial 7XJCM2G0010L9H `
  -Payload C:\my_project\dji_rc\wlm_evil.json `
  -EnableOverlay
```

如果 adb 不在 PATH，可追加 `-Adb C:\platform-tools\adb.exe`。使用其他 APK 路径时追加 `-Apk C:\path\app-debug.apk`。

默认部署会更新 APK、停止 App 工作线程、推送并核对文件哈希、建立 root 通道、复制 toybox 并设置权限、检查射频状态、启用悬浮层和启动界面。脚本不会主动更改保存的射频/网络开关；应用日后的开机入口仍会自动应用已有设置。

如要部署完成后立即按 App 已保存设置执行，在命令末尾追加 `-ApplySavedSettings`。已有设置可能是 `true/true`，因此执行前应确认“配置 → RC Guard”中已保存的值。首次安装默认 `false/false`；覆盖安装保留已有值。

脚本把归一化为 LF 的脚本副本、命令和哈希记录保存在打印出的 `%TEMP%\rcguard-deploy-<随机标识>` 目录。脚本碰到非零返回码、错误文件归属、哈希不一致或通道超时会终止。超时后先检查 root 循环和迟到响应，不连续盲目重跑。

## 4. 部署后验收

只读检查命令：

```powershell
.\android\device\deploy-rcguard.ps1 -Serial 7XJCM2G0010L9H -CheckOnly
adb -s 7XJCM2G0010L9H shell dumpsys accessibility
adb -s 7XJCM2G0010L9H shell cat /sys/class/power_supply/aprimary-bat/temp
```

期望权限：`.sup` 为 0755；toybox 为 root:root 4755；`rcmd/rout` 为应用 UID 所有、0600。不能硬编码 10117、10118 或 10142，应从 `pm list packages -U com.tunnathub.app` 获取。

App 的“配置 → RC Guard → 保存并应用”是正常操作入口。通过电脑复现同一服务路径时，可用：

```powershell
adb -s 7XJCM2G0010L9H shell run-as com.tunnathub.app am start-foreground-service --user 0 -n com.tunnathub.app/.guard.runtime.GuardService --es trigger deployment
# 等服务完成后读取结果；规则较多时可能需要几十秒。
adb -s 7XJCM2G0010L9H shell run-as com.tunnathub.app cat shared_prefs/rc_guard.xml
```

`radio_disabled`、`network_blocked` 是期望状态；`last_report_*_success` 与 detail 才是最近执行结果。检查 `last_report_trigger` 和时间是否更新，不能用旧报告证明本轮成功。

| 操作 | 成功观察值 |
|---|---|
| 关闭射频 | `gpioExported=true, direction=out, value=0, driverBound=false` |
| 恢复射频 | `gpioExported=false, driverBound=true` |
| 阻断网络 | 双栈自有链和实际 UID 跳转存在，末尾有 REJECT |
| 恢复网络 | 双栈自有新旧链与跳转均不存在 |
| 悬浮层 | 电压、电流、功率、温度在状态栏附近显示；温度原始值 285 对应 28.5°C |

`RCGUARD_DJI4/RCGUARD_DJI6` 为当前链，`RCGUARD_OUT/RCGUARD6_OUT` 为历史链。测试公网拒绝时使用目标 UID 发起新连接并观察计数；仅安装规则不能证明所有外传路径均已覆盖。

## 5. 重启验收

真实重启单独执行：

```powershell
adb -s 7XJCM2G0010L9H reboot
adb -s 7XJCM2G0010L9H wait-for-device
adb -s 7XJCM2G0010L9H shell getprop sys.boot_completed
adb -s 7XJCM2G0010L9H shell run-as com.tunnathub.app cat shared_prefs/rc_guard.xml
```

解锁后在开机初期、约 60 秒、约 180 秒分别读取报告，观察 `boot`、`retry-60`、`retry-180`，每次同时核对 GPIO/驱动和双栈规则。系统可能延后闹钟；以报告实际时间为准。最近报告只保留一条，应在各阶段另存输出。首次安装必须启动一次 App，强制停止后也应重新启动，才能测试正常开机行为。

本次设备部署已通过手动服务触发；尚未取得完整冷启动三阶段证据，不应把本节写成已通过验收。

## 6. 已定位故障

| 现象 | 原因与处理 |
|---|---|
| toybox 文件存在却报 Permission denied / inaccessible | root 的 umask 0077 把 `.sup` 建成 0700；通过 root 通道设为 0755 |
| Root channel files are not writable | 通道文件仍归旧 `com.dji.rcguard`；使用本仓库 dispatch，重新按 `com.tunnathub.app` UID 设为 0600 |
| Missing readable injection files | 缺少部署文件或权限不正确；检查 JSON 0644、脚本 0755 |
| 射频命令返回 rc=0，但 GPIO 没变化 | `rloop3` 的 `$c` 不会重新解析管道；必须调用固定 helper，不能往 rcmd 填 `printf ... | dd ...` |
| shell 启动 GuardService 报 not exported | 服务为私有；使用 App UI，或 debug 包的 run-as 命令并指定 `--user 0` |
| 点击后开关意外变化 | Compose 页面滚动使旧坐标失效；重新读取 UI 树，按当前按钮边界操作 |
| APK 流式安装掉线 | 用 `adb push APK /data/local/tmp/...` 后执行 `pm install -r` |
| 状态栏不显示 | 核对无障碍服务已启用且 Bound；安装后可能需要在设置中重新开关该服务 |

## 7. 恢复与卸载

先在 App 中把“关闭 DJI 射频”和“阻断 DJI 公网”均关闭，点击保存并应用。等待结果确认驱动已绑定、自有防火墙链已消失，再卸载 APK。不要通过全局 iptables flush 恢复。

若 App 无法打开，可重新安装同签名 debug APK并恢复；私有通道仍可访问时，可使用固定 helper 的 `enable` 恢复射频。卸载 App 不会自动删除内核防火墙规则或恢复驱动。

部署文件保留在 `/data/local/tmp` 和 `.sup`；若需彻底移除，应先完成上述恢复、停止确切的 rloop3 进程，再逐项删除已记录的部署文件，并把 `wlm_product.cfg.json` 恢复为部署前记录值。不要删除整个 `/mnt/dji_persist` 或清空其他应用的无障碍设置。

## 8. 本次现场记录

设备 `7XJCM2G0010L9H`，RC701 / Android 11，固件 `V01.13.00.04 release-keys`，应用 UID 10142。修复 `.sup` 0700 后，App 触发 `deployment` 返回射频和网络均成功。现场保留已保存的 `radio_disabled=true`、`network_blocked=true`，射频实测 GPIO=0/驱动未绑定，双栈规则覆盖 `[0, 1000, 10110]`。电源悬浮服务已 Bound，温度节点读取 285，即 28.5°C。
