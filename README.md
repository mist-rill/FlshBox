# FishBox

多功能小工具合集 App，界面用 [Miuix](https://github.com/compose-miuix-ui/miuix)（仿小米 HyperOS 风格）。

## 功能

- **截屏**：走 Shizuku 经 system_server 截 secure layers，禁截屏（FLAG_SECURE）的页面也能截。悬浮窗点相机图标截图，图片存相册 `Pictures/FishBox`。
- **录屏**：一帧帧截受保护画面拼成 MP4，15 fps、无声音，禁录屏的页面也能录。两种开录方式：
  - 悬浮窗录屏：点悬浮窗录屏图标开始/停止，录制时悬浮窗自动隐藏，录完不自动回来。
  - 快捷栏录屏：下拉快捷栏的「录屏」瓷砖开始/停止，桌面不留悬浮窗。
  - 录像存相册 `Movies/FishBox`。

## 使用

1. 先启动 Shizuku（无线调试），在 App 设置页打开「连接 Shizuku」授权。
2. 授权悬浮窗后点开始，桌面上出现悬浮窗。
3. 录屏瓷砖需下拉快捷栏点「编辑」手动拖上去。

## 构建

Kotlin + Jetpack Compose + Miuix，需要 compileSdk 37.2、AGP 9.5.3、Gradle 9.6.0、JDK 17。

## 开源协议

GNU Affero General Public License v3.0（AGPL-3.0），见 [LICENSE](LICENSE)。

截屏与录屏的截法参考 [Secure Snap](https://github.com/sazenlabs/secure-snap)（GPL-3.0）。
