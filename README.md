# 阿瑢相机

阿瑢相机（ArongCamera）是一个免费、无广告、无会员的独立 Android UVC 采集卡监看 App，面向 DJI RC Plus 2（Android 11）等没有系统 Camera2 相机服务的 Android 设备，也可以装在其他支持 USB Host/UVC 的 Android 手机上。

它不是阿瑢FLY 的内置功能，包名为 `com.arongfly.camera`。配套的飞控映射软件见 [ArongFLY](https://github.com/WYRCPDD666/ArongFLY)。

## 下载

- [最新 Release](https://github.com/WYRCPDD666/ArongCamera/releases/latest)
- [v1.0.0 APK](https://github.com/WYRCPDD666/ArongCamera/releases/download/v1.0.0/ArongCamera-1.0.0.apk)

APK 使用 Android 调试证书签名，属于侧载版本，不是 Google Play 上架包。发布说明见 [Releases](https://github.com/WYRCPDD666/ArongCamera/releases)。

## 功能

- 基于 [UVCAndroid](https://github.com/shiyinghan/UVCAndroid) 的标准 UVC 接入，支持多种免驱 USB 采集卡；
- 设备列表选择，UVC 设备过滤，多采集卡场景下的自动选择与热插拔回调；
- 实时 MJPEG/YUY2 预览与 16:9 画面；
- 全屏（隐藏/显示控制栏）；
- 分辨率/帧率/格式选择；
- 亮度、对比度、饱和度、锐度、伽马、增益调节；
- 拍照和录像，保存到系统相册的 `Pictures/ArongCamera`、`Movies/ArongCamera`（Android API 29+ 使用 MediaStore）；
- 顶部「图传」：开启本机 HTTP MJPEG 服务器，浏览器访问 `http://<遥控器IP>:8080/`，流地址为 `/stream`；
- 顶部「RTSP」：开启本机 RTSP 服务器，地址 `rtsp://<遥控器IP>:8554/`；
- 底部「推流」：输入 RTMP / RTSP / SRT 地址进行推流，采用 [RootEncoder](https://github.com/pedroSG94/RootEncoder) 的视频编码链路；
- 无广告、无会员、无内购。

## 使用

1. 把 USB 采集卡接到设备的 USB Host/OTG 口（DJI RC Plus 2 使用 USB-A 口），插好 HDMI 视频源并给相机开机。
2. 打开「阿瑢相机」，第一次会弹出 USB 访问权限，允许访问采集卡。
3. 顶部按钮：
   - **设备**：列出当前 UVC 采集卡，手动切换；
   - **图传**：切换 HTTP MJPEG 服务器；
   - **RTSP**：打开 RTSP 服务器界面；
   - **退出**：结束采集。
4. 底部按钮：
   - **分辨率**：选择采集格式；
   - **调节**：摄像头 UVC 参数；
   - **拍照** / **录像**；
   - **全屏**；
   - **推流**：RTSP 地址输入页，支持 RTMP、RTSP、SRT。

HTTP/RTSP 服务器和推流只在 App 处于前台时工作；退出或切到后台时会停止。

## 已验证内容

在当前测试设备（DJI RC Plus 2，Android 11，TCHD Video TC-UB620，VID:PID `048d:6080`）上验证过：

- UVC 实时预览、设备列表、格式切换；
- 拍照文件生成、录像 MP4 生成；
- 全屏与参数面板界面；
- HTTP MJPEG 首页和 `/stream` 能获取到 JPEG 帧；
- 通过本地 RTMP 服务器验证推流：收到 `1280×720@30fps` 的 H.264 流，并成功抓帧；
- RTSP 服务器能启动并返回含 H.264 `sprop-parameter-sets` 的 SDP。

## 已知限制

- **系统级虚拟相机没有包含**：DJI RC Plus 2 的 Bootloader 锁定、无 root，Android 11 没有 Android 16 才提供的官方第三方虚拟相机接口；普通 App 不能把自己的画面注册到系统相机列表。可用替代方案是本项目提供的 HTTP/RTSP 网络摄像头。
- **推流和 RTSP 目前只有视频，没有声音**。采集卡/相机的音频输入尚未接入 RootEncoder。
- RTMP 推流已实际验证；RTSP/SRT 推流以及 RTSP 服务端的远端拉流播放尚未在独立客户端上完整验证。
- Elgato、美乐威 Magewell 等未在本机实测；它们按标准 UVC 设备接入，但 UVCAndroid 当前只支持 MJPEG 和未压缩（例如 YUY2）格式，NV12/H.264 等模式需要额外适配。
- 采集卡输出的颜色取决于相机白平衡/HDR/色彩模式；建议相机输出 1080p SDR/Rec.709。
- 当前应用图标为系统相机占位图标。
- App 目前面向 Android 11 侧载，未做 Google Play 发布和现代 targetSdk 合规适配。

## 构建

要求：

- JDK 17；
- Android SDK（platform 35、build-tools 35.0.0）；
- 可访问 Maven Central、Google Maven 和 JitPack。

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleRelease
```

或者直接 `./gradlew :app:assembleDebug`。本仓库的 release 构建当前复用 Android 调试签名，以便直接侧载；真正对外分发前请替换为私有的 release keystore。

## 项目结构

- `app/src/main/java/com/arongfly/camera/MainActivity.java`：主监看界面、设备列表、拍照/录像、HTTP MJPEG 服务器；
- `app/src/main/java/com/arongfly/camera/PushActivity.java`：RTMP/RTSP/SRT 推流；
- `app/src/main/java/com/arongfly/camera/RtspServerActivity.java`：RTSP 服务器；
- `app/src/main/java/com/arongfly/camera/ArongUvcSource.java`：过滤非 UVC 设备的 RootEncoder 采集源；
- `app/build.gradle`：依赖与构建配置。

## 许可与第三方组件

项目以 GNU GPL v3.0 发布，见 [LICENSE](LICENSE)。主要第三方组件：

- UVCAndroid（Apache-2.0）
- RootEncoder（Apache-2.0）
- RTSP-Server（Apache-2.0）
- AndroidX / Kotlin 运行时（Apache-2.0）

详细链接和声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，Apache-2.0 许可文本见 [licenses/Apache-2.0.txt](licenses/Apache-2.0.txt)。

## 免责声明

本项目是独立第三方工具，与 DJI、美乐威、Elgato 等公司无关。使用 USB 采集卡、推流和 RTSP 服务时请遵守当地法律法规和设备安全要求。
