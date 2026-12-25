# 蓝牙电量 (Bluetooth Battery)

一款使用 **Kotlin + Jetpack Compose (Material 3)** 编写的安卓应用，用于查看当前已连接蓝牙设备的电量。

## 主要功能

- **多通道电量读取**
  - **系统蓝牙协议**：通过系统蓝牙接口读取 HFP / 音频等设备上报的电量。
  - **实时广播监听**：监听 `BATTERY_LEVEL_CHANGED`、设备连接/断开与蓝牙开关状态变化，自动更新列表。
  - **BLE GATT 电池服务探测**：支持连接标准 Battery Service (`0x180F` / `0x2A19`) 读取键鼠、手环等 BLE 设备电量，读完后自动释放 GATT 连接。
- **连接状态与分类展示**
  - 结合 GATT、A2DP/HFP Profile 代理与已配对设备状态识别在线设备。
  - 自动按音频、键鼠外设、穿戴、手机、电脑等分类展示图标，支持「仅已连接 / 全部已配对」筛选。
- **Material 3 体验**
  - 支持 Android 12+ 动态取色与深浅色主题。
  - 顶部汇总已连接设备数与低电量（≤ 20%）预警，列表按连接状态与低电量优先排序。

## 环境要求

- Android 8.0+ (`minSdk = 26`, `targetSdk = 35`)
- JDK 17+ & Android SDK 35
- Gradle 8.8

## 构建与测试

```bash
gradle testDebugUnitTest assembleDebug
```

编译产物位于 `app/build/outputs/apk/debug/app-debug.apk`。
