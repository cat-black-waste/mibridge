# MiBridge

用一台 Android 手机控制另一台 Android 手机（小米 / 红米），纯 Kotlin + Miuix，无 root 依赖。

## 功能

- **投屏控制**：内置 scrcpy-server 5.0.1，H.264 硬解，点击/滑动/按键/音量/电源/通知栏/旋转
- **文件管理**：浏览、上传、下载、重命名、新建目录、批量多选删除/下载
- **应用管理**：列出第三方应用、强制停止、卸载
- **命令终端**：直接在设备上执行 shell
- **实用工具**：远程截图、设备信息、无线调试端口一键开启
- **批量操作**：文件列表多选后批量删除、批量下载

## 构建

只产出 release，R8 全量优化（minify + shrinkResources + fullMode）。

```bash
./gradlew :app:assembleRelease
```

CI 在 `.github/workflows/build.yml`，推 tag 会自动挂到 Release。

## 使用

1. 被控端开启「无线调试」或 `adb tcpip 5555`（需要能 adb 连上）
2. 本机装 MiBridge，在「更多 → 设备」填 IP 和端口，点连接
3. 首次连接手机上会弹「允许 USB 调试」，点允许；之后本 App 的 key 长期有效

## 技术

- `core/Adb.kt`：adb 协议（CNXN/AUTH/OPEN/WRTE/CLSE），RSA 2048 签名
- `core/Sync.kt`：adb sync（LIST/RECV/SEND）
- `mirror/`：scrcpy 启动、H.264 解码、控制消息编码
- UI：Miuix 0.9.5-rc02

## 许可

scrcpy-server 来自 [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy)（Apache-2.0），随 assets 分发。
