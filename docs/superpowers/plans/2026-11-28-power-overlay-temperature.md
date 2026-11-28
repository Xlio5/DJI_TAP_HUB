# Power Overlay Temperature Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 RC Guard 状态栏悬浮文本末尾显示电池温度。

**Architecture:** 由 `PowerTelemetry` 统一生成紧凑状态栏文本，AccessibilityService 只负责展示。温度缺失沿用字段独立降级策略。

**Tech Stack:** Java 17、Android AccessibilityService、JUnit 4。

## Global Constraints

- 文本顺序固定为电压、电流、功率、温度。
- 温度格式为一位小数；不可用时显示 `--°C`。
- 不改变位置、字体、窗口 flag 和刷新周期。

---

### Task 1: 温度文本与悬浮层接入

**Files:**
- Modify: `android/app/src/main/java/com/tunnathub/app/guard/core/PowerTelemetry.java`
- Modify: `android/app/src/main/java/com/tunnathub/app/guard/overlay/PowerOverlayAccessibilityService.java`
- Modify: `android/app/src/test/java/com/tunnathub/app/guard/core/PowerTelemetryReaderTest.java`

**Interfaces:**
- Produces: `PowerTelemetry.statusBarText()` 返回四字段紧凑文本。

- [ ] 修改测试，断言正常温度为 `24.7°C`、缺失温度为 `--°C`，运行并观察失败。
- [ ] 修改 `statusBarText()` 追加温度，更新初始占位和无障碍描述。
- [ ] 运行聚焦测试，确认通过。
- [ ] 运行 `testDebugUnitTest lintDebug assembleDebug`，确认构建通过。
- [ ] 安装 APK 并在 RC701 实机检查悬浮显示。
- [ ] 提交代码和测试。
