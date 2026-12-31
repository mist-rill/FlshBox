# FishBox

多功能小工具合集 App，界面用 [Miuix](https://github.com/compose-miuix-ui/miuix)（仿小米 HyperOS 风格）。目前收录两个工具：**截屏**和**录屏**，共同点是连系统禁止截屏、禁止录屏的页面也能截、也能录。

## 为什么要做这个

有些 App 的页面按系统截图键会弹出「由于应用限制，该页面无法截屏」，录屏录出来是黑的。这类页面在系统里叫 FLAG_SECURE 保护页面，银行、支付、部分视频和考试类 App 常用。

常见解法要 root。FishBox 的思路是借 [Shizuku](https://shizuku.rikka.app/) 的权限：Shizuku 用无线调试启动一次，就能拿到接近系统级的调用能力，不用 root。FishBox 通过 Shizuku 经 system_server 截取受保护的画面层（secure layers），所以保护页面也能截下来。

录屏同理：系统录屏拿到的是画面流，保护页面会被涂黑；FishBox 改成一帧一帧硬截再拼成 MP4，保护页面就录得进去了，代价是帧率低、没声音。

## 功能

### 截屏

- 禁截屏（FLAG_SECURE）的页面也能截，普通页面当然也能。
- 桌面悬浮窗点相机图标截图，图片存相册 `Pictures/FishBox`。

### 录屏

- 禁录屏的页面也能录，录成 MP4，无声音、最高宽 1080。帧率可在录屏页选 10、15、20、24、30 帧，默认 15 帧；帧率越高越流畅，文件也越大，手机截不过来时实际帧率会低于设定。
- 两种开录方式：
  - **悬浮窗录屏**：点悬浮窗录屏图标开始/停止。录制时悬浮窗自动隐藏，不会录进画面；录完不自动回来，想再用回 App 点开始。
  - **快捷栏录屏**：下拉快捷栏的「录屏」瓷砖开始/停止，桌面不留悬浮窗。瓷砖需下拉快捷栏点「编辑」手动拖上去。
- 录像存相册 `Movies/FishBox`。
- 带 DRM 版权保护的视频内容录不了，检测到会停。

## 用法

1. 安装并启动 [Shizuku](https://shizuku.rikka.app/)（无线调试启动，重启手机后要重新启动一次）。
2. 打开 FishBox，在「设置」页打开「连接 Shizuku」，按提示授权。
3. 进「截屏」或「录屏」页，授权悬浮窗后点开始，桌面上出现悬浮窗：上面是截屏，下面是录屏，两个图标都能拖动。
4. 截屏点相机图标；录屏点录屏图标开始，再点一次停止。也可以用快捷栏的「录屏」瓷砖开录和停止。

下载安装包：[Releases](https://github.com/mist-rill/FlshBox/releases)。

## 构建

Kotlin + Jetpack Compose + Miuix，需要 compileSdk 37.2、AGP 9.5.3、Gradle 9.6.0、JDK 17。

## 开源协议

GNU Affero General Public License v3.0（AGPL-3.0），见 [LICENSE](LICENSE)。

截屏与录屏的截法参考 [Secure Snap](https://github.com/sazenlabs/secure-snap)（GPL-3.0）。
