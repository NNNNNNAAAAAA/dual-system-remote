# 双系统遥控

在同一个 Android 手机遥控界面控制 Dune HD Homatics Box R 4K Plus 上的 Android TV 或 CoreELEC / Kodi。应用通过局域网连接盒子，源码使用 Apache-2.0 许可证。

[下载 APK](https://github.com/NNNNNNAAAAAA/dual-system-remote/releases/latest) · [中文使用教程](docs/guide.md) · [English user guide](docs/guide.en.md)

## 项目说明

这是我的自用项目，代码由 OpenAI Codex 编写。我主要在以下设备上使用。

I built this remote for my own setup using code written by OpenAI Codex. Here’s the equipment I use.

- **电视盒子 / TV box** — Dune HD Homatics Box R 4K Plus（Android TV / CoreELEC）
- **投影仪 / Projector** — WEMAX 4K Cinema
- **功放 / AV receiver** — Yamaha RX-V681

使用中可能遇到 Bug。其他设备或系统版本上的问题，我手上可能没有同款设备，无法保证复现或修复。

You may run into bugs. I may be unable to reproduce or fix issues on other devices or OS versions without access to the same hardware.

## 安装和连接

1. 从 GitHub Releases 下载 `DualSystemRemote-<版本>.apk`，在 Android 8.0 或以上的手机上安装。如果系统拦截安装，在打开 APK 的文件管理器里允许安装来自此来源的应用。
2. 将手机和盒子接入同一局域网。打开 **设备 → 添加设备**。两个系统共用 IP 时只填一个地址。IP 不同时，在同一条设备配置里分别填入两个地址。也可以在「附近设备」直接点选设备，自动填入名称和地址，再点「保存并连接」。
3. 盒子运行 **Android TV** 时，点 **配对**，输入电视画面上的 6 位十六进制码。返回、主页、方向、音量和播放键可以立即测试。再次打开应用时会使用已保存的配对身份。
4. 盒子运行 **CoreELEC** 时，填写 Kodi 现有的 HTTP 远程控制端口、用户名和密码。默认端口为 `8080`，以盒子上的实际设置为准。连上时状态卡显示 Kodi 的实际 JSON-RPC API 版本。
5. 保留 **自动** 模式，操作盒子切换系统，等新系统的网络服务上线。应用在前台重试并切换。也可在 **设备 → 连接方式** 临时选择 Android TV 或 Kodi。
6. **红外电源** 分别保存电视盒子、投影仪和功放的电源切换码。粘贴设备对应的原始 Pronto Hex（`0000`），在带 Android 标准红外发射接口的手机上对准设备试发。打开页面可看到发射器是否可用。

网络电源键位于遥控页底部。点 **盒子开关机** 或 **盒子休眠** 后，确认才会发送指令。

## 自定义应用快捷方式

打开 **应用快捷方式 → 新增快捷方式**，填写显示名称和 Android TV 应用包名或深层链接。也可以离线添加、编辑和删除。预设应用同样可以通过 **编辑 → 删除** 移除，移除后重启也会保留更改。预设应用自带图标，编辑时可以从手机选择图片。自定义项未选图片时显示名称首字。快捷方式保存在手机上，所有已保存的 Android TV 共用这份列表。连接支持应用启动功能的 Android TV 后，点快捷方式即可发送启动请求。包名启动依赖电视端的应用商店支持，有可用深层链接时可以直接填链接。[Android TV Remote 启动方式](https://www.home-assistant.io/integrations/androidtv_remote/#launching-apps)

## 盒子端助手

从同一个 GitHub Release 下载 `DualSystemRemote-TV-Assistant-<版本>.apk`，在盒子的 Android TV 系统安装。手机连接同一盒子后，在 **应用快捷方式 → 从盒子选择** 发起同步。首次在电视上核对手机确认码并点 **允许**。选中应用添加后，快捷方式显示盒子原生图标。已有包名快捷方式同步后也会带入原生图标，手动选择的图片优先显示。

同步时助手通过局域网加密连接将应用目录传给手机。启动经同步的包名快捷方式时，助手验证手机签名后打开应用。此流程使用 Android TV 遥控协议拉起助手，盒子须支持自定义应用链接，手机和盒子须处在可互访的 IPv4 局域网。Kodi、方向键和其他原有遥控功能继续独立使用。

## 功能

| 功能 | Android TV Remote v2 | CoreELEC / Kodi |
| --- | --- | --- |
| 握手 | TLS、屏幕配对码、配对后校验电视证书 | HTTP JSON-RPC Ping、API 版本、指令清单 |
| 遥控 | 方向、长按、确认、返回、主页、菜单、媒体键 | 方向、确认、返回、主页、菜单、媒体键，长按确认打开上下文菜单 |
| 文字 | 已启用远程 IME 时输入，电视请求输入时弹出键盘 | 通过 `Input.SendText` 发送 |
| 音量与电源 | 按协商能力提供音量状态与电源键 | 音量、静音，Kodi 支持时可休眠 |
| 附加控制 | 显示前台应用和打开自定义应用快捷方式 | 播放信息、海报、进度、字幕、音轨、电影／剧集／音乐浏览与播放 |

触控板使用方向键移动焦点。Android TV 深链依赖电视上相应应用的链接处理能力。网络电源依赖设备在待机时是否保持服务。红外需要标准发射器和与型号匹配的码，首版内置三个自定义电源位置。Kodi 首版使用 HTTP。播放列表、收藏管理、章节选择、自定义布局和 WebSocket 属于后续功能。

设备配置保存在手机上。Kodi 密码使用 Android Keystore 的 AES-GCM 加密保存，Kodi 的 HTTP Basic 认证按既有局域网服务发送。Android TV 客户端私钥由 Android Keystore 保管。应用前台启动局域网发现和会话，进入后台后关闭。DHCP 地址变化时，可用已保存的 mDNS 服务名重新发现对应地址。若服务名也变了，在设备设置中重新选择该盒子或填写新地址。

## 应用更新

手机遥控器和电视助手打开时会自动检查 GitHub Releases。下载后会校验包名、版本、SHA-256 和签名，再提示安装。可以打开 **应用更新** 手动检查或关闭自动检查。GitHub 暂时不可用时会尝试从局域网更新。

旧版通过已有局域网更新服务升级一次，或手动覆盖安装。首次从应用内安装时，按 Android 提示允许应用安装 APK。

### 发布新版

递增有改动端的 `versionCode` 和 `versionName`，用与现有安装一致的签名构建 APK。每条 GitHub Release 带两个端的 APK 和两个更新清单。单端更新时，另一端沿用原版本。

在 `docs/releases/<标签>.md` 写好本次中英文更新内容，分别放在 `## 更新内容` 和 `## What's new` 下。[示例](docs/releases/v0.1.17.md)。脚本会检查两段内容，并自动附上中英文教程链接和上面的项目说明。也可以通过 `--notes-file changes.md` 指定同格式的文件。

将下方的标签换成新版本，先推送源码和标签，再上传 Release 附件。准备附件需要 Python 3.11 或以上。

```powershell
$tag = "v0.1.17"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :agent:assembleDebug
if ($LASTEXITCODE -ne 0) { throw "Build failed" }
python tools/prepare_github_release.py $tag
if ($LASTEXITCODE -ne 0) { throw "Release preparation failed" }
$folder = "dist/github/$tag"
gh release create $tag --draft --verify-tag --title $tag --notes-file "$folder/release-notes.md"
if ($LASTEXITCODE -ne 0) { throw "Draft creation failed" }
$assets = Get-ChildItem $folder -File | Where-Object Extension -in ".apk", ".json"
gh release upload $tag $assets.FullName
if ($LASTEXITCODE -ne 0) { throw "Asset upload failed" }
gh release edit $tag --draft=false --latest
```

维护分支可在 `gradle.properties` 修改 `dualremoteUpdateRepository`，让客户端更新地址和发布说明里的教程链接使用同一个仓库。

## 自行构建

用支持 Android Gradle Plugin 9.4.1 的 Android Studio 打开本目录，安装 JDK 21、Android SDK 37 和 Build Tools 37.0.0。配置 Android Studio 的 SDK 路径或 `ANDROID_HOME`，然后运行：

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

盒子端助手可用同一工程执行 **:agent:assembleDebug** 构建。macOS / Linux 可运行 `sh ./gradlew :app:assembleDebug :app:testDebugUnitTest`。默认 APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。工程按包拆分为统一指令模型、Android TV、Kodi、发现、凭据存储、红外、连接管理和 Compose 界面。测试 APK 使用调试签名，重编译的更新包需要用同一签名才能覆盖安装。

## Dune HD 与小米手机验证

1. 在 Android TV 验证首次配对、退出再进后的免配对连接、方向和播放键。在电视的搜索框里测试文字。
2. 通过现有方式进入 CoreELEC。在应用里等待出现 **CoreELEC / Kodi**，然后播放一条媒体库内容，测试进度、字幕和音轨。
3. 切回 Android TV，等待状态恢复。再分别关闭和打开手机 Wi-Fi，验证自动重连。
4. 导入投影仪或功放的电源码，在设备前短距离试发，再按实际距离测试。记录手机和目标设备的完整型号、码源与实际效果。

若无法连接，请记录出问题的步骤、界面状态、盒子系统版本和 Kodi HTTP 端口。开启手机 USB 调试后可提取本应用的连接状态日志：

```powershell
adb logcat -d -s DualRemote:D AndroidRuntime:E
```

日志包含连接阶段与异常类型。分享前可以删去其他应用的 AndroidRuntime 输出，密码和配对码无需提供。

## 图标素材

预设应用标识来自 Simple Icons 15.0.0，其许可文本随工程和 APK 提供。[Simple Icons](https://github.com/simple-icons/simple-icons/tree/15.0.0)

## 协议参考

- AltRemote（MIT）。核对了本机镜像的 `85394f5`（2026-11-10）。其原生 Kotlin 实现用于交叉确认配对、TLS 客户端密钥参数和 Android TV 链接能力。许可文本随工程和 APK 提供。[AltRemote 源码](https://github.com/soupfly/AltRemote)
- androidtvremote2（Apache-2.0）。使用其维护的 Polo 和 Remote v2 报文定义交叉确认字段、握手状态、保活和 IME。[androidtvremote2 源码](https://github.com/tronikos/androidtvremote2)
- Kore（Apache-2.0）。核对了本机镜像的 `5c686f6`（2025-11-11），参考 HTTP mDNS 服务名、导航指令和媒体图片路径。应用按 Kodi API 自行实现客户端。[Kore 源码](https://github.com/xbmc/Kore) · [Kodi JSON-RPC 文档](https://kodi.wiki/view/JSON-RPC_API)
