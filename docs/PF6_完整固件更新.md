# PF6 图传供电完整固件

固件版本 `1.6.91-pwr-en`，配套 App `1.6.100 / 130`。

## 更新内容

- 更新 web_server、usb_tund、dji_rc、v3s_adb_rc，使用 Buildroot GCC 12.3.0，与基线 rootfs 的 glibc 匹配。
- 在已验证 PG2 DTB 的基础上删除 PF6 的 USB ID 检测属性；保留 MMC1 disabled，PG2 状态灯继续可用。
- 使用已验证 rootfs 派生，保留 inittab、启动脚本和 172.20.10.3 调试 IP。
- 保留基线镜像的 SPL/U-Boot 和 kernel，新 rootfs 同时填充 A/B 槽。
- 全量镜像清空持久化配置和 A/B 控制状态，首次启动默认手动供电、PF6 初始化低电平。原有自定义配置需要重新设置。

## 产物与刷写

产物目录为 `ubuntu/build_v3s/release_20261205_pf6_release/`：

- `spi_image_v1.6.91-pwr-en_16MB.bin`：16MB 全量 SPI 镜像，包含 DTB 和双槽 rootfs，首次更新 PF6 使用此文件。
- `rootfs_v1.6.91-pwr-en.squashfs`：仅 rootfs，不会更新 DTB。未释放 PF6 的设备不能只通过网页上传这个文件完成更新。
- `TUN_NAT_HUB_1.6.100.apk`：配套 Android App。
- `manifest.json`：源码信息、基线哈希、产物大小和 SHA-256。

使用已有的全量 SPI 烧录方式，选择全量 bin 并从地址 0 写入。FEL 方式示例（设备先进入 FEL）：

```sh
sunxi-fel ver
sunxi-fel spiflash-write 0 spi_image_v1.6.91-pwr-en_16MB.bin
# 若当前 sunxi-fel 支持读回，则读取整片后比较 SHA-256：
sunxi-fel spiflash-read 0 16777216 readback.bin
sha256sum spi_image_v1.6.91-pwr-en_16MB.bin readback.bin
```

烧写前备份原镜像和自定义配置。上述命令仅用于已连接的目标 V3s，本次构建不会自动刷写。

启动后安装配套 APK，配置 → 外部图传供电，检查 PF6 ready，并实测开启/关闭电平。完整电源逻辑见 `PF6_图传供电控制.md`。构建与镜像校验通过不代表上板供电时序已验收。

## 可复现构建

Windows 中先记录 `git rev-parse HEAD`。在 WSL Ubuntu-20.04 中以 root 运行 `scripts/build_pwr_firmware.py`，参数示例：

```sh
python3 scripts/build_pwr_firmware.py \
  --base-rootfs /mnt/c/my_project/TUN_NAT_HUB/backup/release_20261122_190116_v1.6.90-pg2-led/rootfs_v1.6.90-pg2-led_20261122_190116.squashfs \
  --base-spi /mnt/c/my_project/TUN_NAT_HUB/backup/spi_image.bin \
  --base-dtb /mnt/c/my_project/TUN_NAT_HUB/backup/release_20261122_190116_v1.6.90-pg2-led/licheepi_zero_dtb_v1.6.90-pg2-led_20261122_190116.dtb \
  --toolchain /home/xlong/v3s/buildroot-2024.02/output/host/bin \
  --source-commit <Windows中记录的提交号> \
  --out /path/to/new-release-directory
```

输出目录必须不存在。脚本核对分区容量、DTB 的 PF6 释放和 PG2 保留、双槽镜像内容、rootfs 读回二进制和基础配置。实际 rootfs B 起点由 4576KiB A 槽计算为 `0xB88000`，不是部分旧文档取整写的 `0xB90000`。
