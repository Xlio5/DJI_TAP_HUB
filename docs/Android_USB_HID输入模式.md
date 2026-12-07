# Android USB HID 输入模式

版本：App 1.6.101（131）。配置 → RC 输入链路 → Android USB HID。

## 数据路径

内置 USB 设备 `2CA3:1501` → Android UsbManager/UsbRequest → 六轴解析 → 原有 Android 融合与 RCMSG → V3s。

HID 读取只需要 USB 授权，不需要 root、Shizuku 或 ADB。此模式不启动 40007 读取，不依赖 V3s 数据。偏移16低四位按参考解析为暂停、返回、录像、拍照；偏移17低五位为上、下、左、右、中。参考 App 通过 Activity.dispatchKeyEvent 收取 F1–F6（keyCode 131–136）作为 L1–R3，本项目使用相同普通 Android 输入路径。拨杆需要 App 在前台；C1/C2/C3、对焦等未确认的信号未虚构 HID 位。

本地通道：CH1–6 六轴；CH7 左三段，CH8 右三段（收到按下事件后记住位置，首次默认为中位）；CH9 录像、CH10 拍照、CH11 暂停、CH12 返回、CH13 上、CH14 下、CH15 左、CH16 右。按键按下2000/放开1000；五维中键和L1–R3瞬时状态另在按键区显示。本地固定映射独立于V3s自定义映射。

## 使用

1. 安装 APK，打开 App。HID 使用独立前台服务，无需先连接 V3s 或启动 VPN。
2. 配置中选择 Android USB HID。此时向 V3s 请求既有 `android_fusion` 输入模式，本地保存 `android_hid`。
3. 接受内置设备的 USB 授权。授权拒绝后重新选择此模式可重试；权限请求有 30 秒限频。
4. 遥控页顶部 HID 显示一秒窗口的有效报告到达速率，与约50Hz周期通道发布率区分。
5. 切换到其他输入模式或停止服务时取消 USB 请求、释放接口并关闭连接。

使用 `claimInterface(interface, true)` 接管接口，可能影响系统 HID 输入和其他 DJI App；避免同时运行参考采集 App。具体影响需在目标固件验证。

## 解析规则

接受长度至少 18 字节、首字节为 02 的报告，读取偏移 4、6、8、10、12、14 的小端 uint16，减 1024 后按项目 ±660 范围限幅。暂按原始槽位 `[2,3,1,0,4,5]` 对应项目 `[RH,RV,LV,LH,拨轮1,拨轮2]`；该排列依据参考实现的内部通道顺序，物理方向与拨轮顺序仍需实机标定。

不沿用参考 App 的 14ms 节流或序号去重，每份有效报告均更新样本与到达速率，周期回传仍沿用原有约 50Hz 发布器。六轴全零报告不更新。HID 样本超过 300ms 失效，轴归中、瞬时按键清零；左右三段保留本次运行记住的位置。

## HID + DUSS 补充

HID 模式同时绑定本地 DUSS 服务，订阅 DJI `ProtocolManager` 的 `06/AE` 数据包；不使用 ADB、root 或 TCP 40007。六轴、录像、拍照、暂停、返回和五维键继续来自 HID；DUSS 只补充对焦、返航、ARM（现有 aircraft 字段）、C1/C2/C3、模式和扩展状态（dial）。不会对同一按键将两路状态相或。

DUSS 状态超过 1 秒不更新则停止补充，HID 超过 300ms 则仍按原逻辑清零。C4/FN 尚未加入现有 RCMSG 字段，不宣称全部控件均已支持。DUSS 更新由发布循环每 5ms 检查，按键变化可触发提前发布。

此实现针对 RC701 当前安装的 `com.dji.agrasx`：参考程序使用 DJI 进程名接入厂商框架，本项目采用同样方式，服务仍属于本项目 UID。JNI 桥仅申请 `Lcom/dji/protocol/` 隐藏 API 访问。不同系统版本的权限检查可能不同，需以 `TUN[DussRc]` 的首包日志确认收包，不能仅凭订阅日志判断成功。

编译需要设置 `GSTREAMER_ROOT_ANDROID` 指向含 `arm64/` 的 SDK，执行 `gradlew.bat testDebugUnitTest lintDebug assembleDebug`。新增纯解析测试覆盖短帧拒绝、补充字段、HID 来源优先及超时失效。

## 验证状态

实机已确认 DUSS 订阅成功，并在约25秒内收到500个17字节数据包。仍需操作每个物理控件核对映射。

单元测试覆盖小端解析、排列、中心/满量程、短帧/错误 report ID/全零报告、HID 新鲜窗口、40007 REC/SHOT 保留和固件模式映射。

实机已确认系统能弹出 DJI Virtual Joystick 授权，并成功接管 `2CA3:1501 interface=0 endpoint=129`。HID 使用独立 HidRcService，未连接 V3s 时也发布本地通道，VPN 链路运行时才转发 UDP。仍需逐个移动四杆和拨轮，核对实际方向、频率及接口释放行为。
