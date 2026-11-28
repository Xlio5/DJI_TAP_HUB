# RC Guard 单 APK 集成 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有 TUN_NAT_HUB Android APK 中集成可配置的射频关闭、DJI 公网阻断、电源遥测与悬浮显示，并在开机立即执行及约 60/180 秒幂等重试。

**Architecture:** 将来源 RC Guard 的已测 Java 核心迁入 `com.tunnathub.app.guard`，危险操作由独立前台服务串行执行，现有 `BootReceiver` 只负责触发调度。Compose 配置卡片通过仓库/状态模型修改期望值并观察实际结果，不与 VPN 生命周期耦合。

**Tech Stack:** Android 11/SDK 34、Kotlin、Java 17、Jetpack Compose、JUnit 4、SharedPreferences、AlarmManager、AccessibilityService、iptables/ip6tables、RC701 sysfs。

## Global Constraints

- 首次安装的射频关闭和网络阻断默认值必须都是 `false`。
- 每次立即执行或重试都必须重新读取最新偏好，不能缓存开机时的值。
- 开机目标时序为立即、约 60 秒、约 180 秒；重试允许被系统小幅延后。
- 射频与网络结果独立记录；任一失败不能掩盖另一项结果。
- 只管理 `RCGUARD_DJI4`、`RCGUARD_DJI6` 及历史 `RCGUARD_OUT`、`RCGUARD6_OUT`，禁止全局 flush。
- 不改变现有 USB/VPN 自启、ADB 摇杆采集和 RCMSG 路径。
- 不提交 `ubuntu/build_linux/`、`ubuntu/build_v3s/` 或设备生成物。

---

## 文件结构

- 创建 `android/app/src/main/java/com/tunnathub/app/guard/settings/GuardPreferences.kt`：持久化期望状态和最近结果。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/model/GuardModels.kt`：统一命令、射频、网络、聚合状态类型。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/privilege/RootChannelTransport.java`：封装既有 root 通道和能力探测。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/radio/RadioController.java`：射频操作和最终状态读取。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/network/{FirewallPlan,OwnedJumpParser,PackageDjiUidResolver,NetworkController}.java`：双栈规则生命周期。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/power/{PowerTelemetry,PowerTelemetryReader,SysfsPowerValueSource}.java`：电源采样。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/overlay/{PowerOverlayAccessibilityService,PowerOverlayPlacement}.java`：悬浮显示。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/runtime/{GuardController,GuardService,GuardScheduler,GuardRetryReceiver}.kt`：执行与重试。
- 创建 `android/app/src/main/java/com/tunnathub/app/guard/ui/GuardPanel.kt`：配置卡片和状态刷新。
- 修改 `android/app/src/main/java/com/tunnathub/app/BootReceiver.kt`、`MainActivity.kt`、`android/app/src/main/AndroidManifest.xml` 和对应资源：接入入口。
- 在 `android/app/src/test/java/com/tunnathub/app/guard/` 下按模块建立 JVM 测试。

### Task 1: 建立状态模型与安全默认设置

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/model/GuardModels.kt`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/settings/GuardPreferences.kt`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/settings/GuardPreferencesTest.kt`

**Interfaces:**
- Produces: `GuardDesiredState(radioDisabled: Boolean, networkBlocked: Boolean)`、`GuardRunReport`、`GuardPreferences.loadDesired()`、`saveDesired()`、`loadLastReport()`、`saveLastReport()`。

- [ ] **Step 1: 写失败测试**，使用临时 `SharedPreferences` 替身断言空存储返回 `GuardDesiredState(false, false)`，保存后可重新读取，并断言射频和网络子结果可分别序列化。
- [ ] **Step 2: 运行失败测试**：`cd android; .\gradlew.bat testDebugUnitTest --tests "*GuardPreferencesTest"`；预期因类型尚不存在而编译失败。
- [ ] **Step 3: 实现最小状态类型与存储**；最近结果必须包含 `trigger`、`startedAtEpochMs`、`radioResult`、`networkResult`，禁止只存一个总成功布尔值。
- [ ] **Step 4: 重跑同一测试**；预期 `BUILD SUCCESSFUL`。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add RC Guard state preferences"`。

### Task 2: 移植特权通道并锁定命令边界

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/privilege/RootTransport.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/privilege/RootChannelTransport.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/privilege/ProcessTransport.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/privilege/DispatchSecurityTest.java`

**Interfaces:**
- Produces: `boolean ensureReady()`、`CommandResult execute(List<String> fixedCommand)`、`String diagnostic()`。

- [ ] **Step 1: 从来源测试移植命令注入、过期结果文件和非 root 身份测试**，增加“通道未就绪不得执行射频/防火墙命令”的断言。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*DispatchSecurityTest"`；预期缺少实现而失败。
- [ ] **Step 3: 最小迁移 `/data/local/tmp/wlm_evil.json`、`dispatch.sh`、`rcmd`、`rout` 通道**；所有动态值通过白名单数字/固定路径生成，结果校验请求标识和实际 `uid=0`。
- [ ] **Step 4: 重跑测试并执行** `cd android; .\gradlew.bat lintDebug`；预期测试通过且无新增 fatal lint。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add guarded root command channel"`。

### Task 3: 移植射频控制与实测判定

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/radio/RadioControl.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/radio/RadioState.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/radio/RadioController.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/radio/RadioControllerTest.java`

**Interfaces:**
- Consumes: `RootTransport.execute(...)`。
- Produces: `RadioResult apply(boolean disabled)`、`RadioState observe()`。

- [ ] **Step 1: 移植并扩充测试**：关闭顺序必须为 unbind→export→direction out→value 0；恢复为 value 1→unexport→bind；重复操作只按最终 GPIO/绑定状态判定。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*RadioControllerTest"`；预期失败。
- [ ] **Step 3: 使用固定驱动路径、设备名和 GPIO353 实现控制**，沿用 `toybox dd`，每次写入后重新观察；通道未就绪返回带阶段的失败结果。
- [ ] **Step 4: 重跑测试**；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add observed RC701 radio control"`。

### Task 4: 移植 DJI UID 解析和双栈防火墙计划

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/DjiUidResolver.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/PackageDjiUidResolver.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/FirewallPlan.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/OwnedJumpParser.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/network/FirewallPlanTest.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/network/OwnedJumpParserTest.java`

**Interfaces:**
- Produces: `SortedSet<Integer> resolve()`、`List<List<String>> buildEnablePlan(Set<Integer>)`、`buildDisablePlan()`。

- [ ] **Step 1: 写失败测试**，覆盖 UID0/1000、`com.dji.*` 去重，IPv4/IPv6 局域网例外、UID0 DNS 例外、新旧链清理，以及不删除非本应用跳转。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*FirewallPlanTest" --tests "*OwnedJumpParserTest"`；预期失败。
- [ ] **Step 3: 实现纯规则计划和严格自有跳转解析**；包解析使用 Android `PackageManager`，不硬编码现场 UID。
- [ ] **Step 4: 重跑测试**；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): build owned DJI firewall plans"`。

### Task 5: 执行网络规则并验证最终状态

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/NetworkControl.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/network/NetworkController.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/network/NetworkControllerTest.java`

**Interfaces:**
- Consumes: `RootTransport`、`FirewallPlan`、`DjiUidResolver`。
- Produces: `NetworkResult apply(boolean blocked)`、`NetworkState observe()`。

- [ ] **Step 1: 写失败测试**，模拟部分命令失败、IPv4 成功而 IPv6 失败、关闭时遗留旧链、观察输出不符和重复启用。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*NetworkControllerTest"`；预期失败。
- [ ] **Step 3: 串行执行计划并在结尾读取 `iptables-save`/`ip6tables-save`**；分别记录双栈结果、UID 清单和观察状态。
- [ ] **Step 4: 重跑测试**；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): apply and verify DJI network guard"`。

### Task 6: 集成控制器、前台服务和开机重试

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/runtime/GuardController.kt`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/runtime/GuardService.kt`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/runtime/GuardScheduler.kt`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/runtime/GuardRetryReceiver.kt`
- Modify: `android/app/src/main/java/com/tunnathub/app/BootReceiver.kt`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/runtime/GuardControllerTest.kt`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/runtime/GuardSchedulerTest.kt`

**Interfaces:**
- Produces: `GuardController.apply(trigger: String): GuardRunReport`、`GuardScheduler.onBoot(context)`、`GuardScheduler.applyNow(context, trigger)`。

- [ ] **Step 1: 写失败测试**，断言每次执行重新读取偏好、两模块都被调用且结果独立保存；调度生成立即、60,000ms、180,000ms 三个触发，request code 不同。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*GuardControllerTest" --tests "*GuardSchedulerTest"`；预期失败。
- [ ] **Step 3: 实现单线程前台服务和显式重试广播**；`BootReceiver` 的 `ACTION_BOOT_COMPLETED` 分支先调用 `GuardScheduler.onBoot()`，再保留原 USB/VPN 扫描；重试使用 `setAndAllowWhileIdle()`。
- [ ] **Step 4: 声明 `GuardService` 为非导出 `specialUse` 前台服务、`GuardRetryReceiver` 为非导出接收器，并运行** `cd android; .\gradlew.bat testDebugUnitTest lintDebug`；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): apply RC Guard at boot with retries"`。

### Task 7: 移植电源遥测

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/power/PowerValueSource.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/power/SysfsPowerValueSource.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/power/PowerTelemetry.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/power/PowerTelemetryReader.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/power/PowerTelemetryReaderTest.java`

**Interfaces:**
- Produces: `PowerTelemetry read()`，每个字段允许独立不可用。

- [ ] **Step 1: 写失败测试**，覆盖 µV/µA 换算、温度十分之一换算、负电流和负功率、超大值不溢出、单字段缺失不变成零。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*PowerTelemetryReaderTest"`；预期失败。
- [ ] **Step 3: 实现只读 sysfs 采样和格式化模型**，功率用转换后的 `Double` 相乘。
- [ ] **Step 4: 重跑测试**；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add signed RC701 power telemetry"`。

### Task 8: 加入无障碍电源悬浮层

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/overlay/PowerOverlayPlacement.java`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/overlay/PowerOverlayAccessibilityService.java`
- Create: `android/app/src/main/res/xml/power_overlay_accessibility_service.xml`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/overlay/PowerOverlayPlacementTest.java`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/overlay/PowerOverlayManifestTest.java`

**Interfaces:**
- Consumes: `PowerTelemetryReader`。
- Produces: 每秒更新且不可触摸/不可聚焦的顶部悬浮文本。

- [ ] **Step 1: 写失败测试**，断言 48dp 高、右偏移 168dp、顶部右对齐、三项窗口 flag、缺失值 `--V/--A/--W` 和 manifest 的无障碍声明。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*PowerOverlay*"`；预期失败。
- [ ] **Step 3: 实现服务生命周期**：后台单线程读取、主线程更新、停止后丢弃迟到结果、销毁时移除窗口并关闭执行器。
- [ ] **Step 4: 重跑测试并执行** `cd android; .\gradlew.bat lintDebug`；预期通过。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add power accessibility overlay"`。

### Task 9: 接入 Compose 配置与现场诊断

**Files:**
- Create: `android/app/src/main/java/com/tunnathub/app/guard/ui/GuardPanel.kt`
- Create: `android/app/src/main/java/com/tunnathub/app/guard/ui/GuardViewModel.kt`
- Modify: `android/app/src/main/java/com/tunnathub/app/MainActivity.kt`
- Test: `android/app/src/test/java/com/tunnathub/app/guard/ui/GuardUiStateTest.kt`

**Interfaces:**
- Consumes: `GuardPreferences`、`GuardScheduler.applyNow()`、各模块只读状态、`PowerTelemetryReader`。
- Produces: 配置页内 RC Guard 卡片；`saveAndApply(radioDisabled, networkBlocked)`。

- [ ] **Step 1: 写失败测试**，断言编辑值与已保存值分离，保存成功才更新期望状态，执行中禁止重复提交，错误时保留射频/网络分项详情。
- [ ] **Step 2: 运行** `cd android; .\gradlew.bat testDebugUnitTest --tests "*GuardUiStateTest"`；预期失败。
- [ ] **Step 3: 实现 ViewModel 与 GuardPanel**，加入“保存并应用”“刷新状态”“打开无障碍设置”；在现有 `Tab.CONFIG` 内容中插入卡片，不增加 launcher Activity 或顶层 Tab。
- [ ] **Step 4: 运行** `cd android; .\gradlew.bat testDebugUnitTest assembleDebug`；预期通过并生成 `android/app/build/outputs/apk/debug/app-debug.apk`。
- [ ] **Step 5: 提交**：`git commit -m "feat(android): add RC Guard configuration panel"`。

### Task 10: 整体验证、设备部署与恢复演练

**Files:**
- Modify: `README.md`
- Create: `docs/RC_Guard_集成与验收.md`

**Interfaces:**
- Consumes: 完整 APK 和 RC701 设备。
- Produces: 可复现的构建、部署、冷启动验收和恢复记录。

- [ ] **Step 1: 执行全量静态验证**：`cd android; .\gradlew.bat clean testDebugUnitTest lintDebug assembleDebug`；预期 `BUILD SUCCESSFUL`。
- [ ] **Step 2: 检查工作树**：`git diff --check; git status --short`；预期无空白错误，构建目录不进入暂存区。
- [ ] **Step 3: 通过电脑 ADB 安装 APK，先保持两个危险开关关闭**；打开配置页确认 root 通道、电源和实测状态可读，原 VPN/USB/摇杆功能正常。
- [ ] **Step 4: 静态安全状态下依次验证射频关闭、重复关闭、恢复**；每步保存 GPIO353、驱动绑定状态和应用结果，不在飞行或关键控制任务中执行。
- [ ] **Step 5: 依次验证网络启用、重复启用、关闭**；保存实际 UID 集、IPv4/IPv6 自有链、拒绝计数、局域网连通性，并确认关闭后新旧自有链均消失。
- [ ] **Step 6: 对照原始 sysfs 验证电量/电压/电流/功率/温度，启用无障碍后检查悬浮层不遮挡、不抢触摸，禁用服务后窗口立即清理。**
- [ ] **Step 7: 保存期望状态后执行真实冷启动**；分别在启动后、约 60 秒、约 180 秒采集 `logcat`、最近触发来源、射频实测状态和双栈规则，期间修改一次设置以证明重试会重新读取偏好。
- [ ] **Step 8: 执行恢复演练**：关闭两个期望开关并保存应用，确认驱动已绑定、自有防火墙链已清理，再记录可安全卸载。
- [ ] **Step 9: 把实际命令、观察值、固件版本和已知限制写入 `docs/RC_Guard_集成与验收.md`，README 只链接该文档并说明默认关闭。**
- [ ] **Step 10: 提交**：`git commit -m "docs(android): document RC Guard deployment and recovery"`。

## 最终审查门

- [ ] 使用 `requesting-code-review` 对比本设计、来源测试和最终 diff，重点检查默认值、命令边界、自有链清理及现有 VPN/USB 行为回归。
- [ ] 修复审查问题后再次运行 `cd android; .\gradlew.bat clean testDebugUnitTest lintDebug assembleDebug`。
- [ ] 使用 `verification-before-completion` 核验最新输出，不用旧构建结果宣称完成。
- [ ] 只有冷启动三次触发和恢复演练都有设备证据后，才将功能标记为“整机验收通过”。
