# PF6 / PWR_EN 外部图传供电

PF6 为高电平有效的外部图传供电控制，按 Allwinner 主 GPIO 编号为 `5*32+6=166`，由 `web_server` 独占申请 `/dev/gpiochip0` line 166，consumer 为 `PWR_EN`。

## 启动与操作

- GPIO 申请时通过同一个 ioctl 设置输出模式和初始低电平。
- 首次配置默认手动模式，每次 web_server 启动关闭供电。
- 自动模式保存到既有 SPI 配置的 `pwr_auto_on` 字段。服务启动后先初始化低电平，读取配置后拉高。
- 手动开关只改变本次运行的输出，不保存当前开关值。切换启动模式只改变下次启动行为，当前供电通过独立按钮调整。
- GPIO 申请失败时接口返回不可用，App 显示错误。正常退出释放前拉低；进程崩溃、内核启动和 SoC 复位期间的电平不由用户态保证。

App 入口：配置 → 外部图传供电。选择“上电自动开启”或“手动开启”，通过“开启供电/关闭供电”控制当前输出。配置存于 V3s，App 重新安装不影响该配置。

## 接口

```sh
curl http://192.168.144.66:8080/api/power
# {"auto_on":false,"enabled":false,"ready":true}
curl -X POST -H 'Content-Type: application/json' -d '{"auto_on":true}' http://192.168.144.66:8080/api/power
curl -X POST -H 'Content-Type: application/json' -d '{"enabled":true}' http://192.168.144.66:8080/api/power
curl -X POST -H 'Content-Type: application/json' -d '{"enabled":false}' http://192.168.144.66:8080/api/power
```

`enabled` 是成功写入 GPIO 的命令状态，不是外部电源电压反馈。无效参数返回 400，GPIO 不可用返回 503，写入或持久化失败返回 500。

## 固件与实机验收

需要更新 V3s 的 web_server、Android APK，以及释放 PF6 的 DTB。板级基础 DTS 原先把 PF6 分配给 `usb0_id_det-gpios`；本次已在 dock DTS 中用 `/delete-property/` 移除该属性，USB 保持 `dr_mode = "peripheral"`。没有添加永久占用 PF6 的 gpio-hog。

设备树源码位于 WSL Ubuntu-20.04 的 `/home/xlong/v3s/linux/arch/arm/boot/dts/allwinner/sun8i-v3s-licheepi-zero-dock.dts`。仓库补丁位于 `ubuntu/device-tree/0001-rc701-hub-release-pf6-pwr-en.patch`。在未应用修改的对应内核树中执行：

```sh
cd /home/xlong/v3s/linux
patch --dry-run -p1 < /path/to/TUN_NAT_HUB/ubuntu/device-tree/0001-rc701-hub-release-pf6-pwr-en.patch
patch -p1 < /path/to/TUN_NAT_HUB/ubuntu/device-tree/0001-rc701-hub-release-pf6-pwr-en.patch
make ARCH=arm CROSS_COMPILE=arm-linux-gnueabihf- allwinner/sun8i-v3s-licheepi-zero-dock.dtb -j4
```

2026-12-05 已编译并反编译检查 DTB：USB PHY 中无 `usb0_id_det-gpios`，USB OTG 仍为 peripheral。该产物 SHA-256：`f41cbcf7a86c8e7a050b4d6b02ec9235d04b6ac89e0bd9b0fb8890bb83658d92`。尚未烧录设备；设备必须加载新 DTB 后才能释放 PF6。该修改只释放 Linux 的引脚占用，未配置复位阶段的输出电平。

1. 检查 gpiochip0 的 line offset 与 PF6 映射，并检查现有 PF6 pinmux/consumer。
2. 用示波器确认初始化时低电平，手动模式下保持关闭；App 开启时为高电平，关闭时为低电平。
3. 保存自动开启并重启 V3s，确认服务启动后供电导通。
4. 保存手动模式，手动开启后重启，确认不会恢复上次手动开启状态。
5. 模拟引脚占用和网络断开，确认 App 显示失败，不显示假成功。

如果要求从硬件上电瞬间至用户态启动前始终低电平，需要在原理图加入适当下拉并配合 SPL/U-Boot/内核设备树初始化；仅更新应用和 web_server 不能保证该阶段。
