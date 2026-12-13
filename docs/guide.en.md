# Dual System Remote user guide

[中文使用教程](guide.md) · [Download APKs](https://github.com/NNNNNNAAAAAA/dual-system-remote/releases/latest)

Use your Android phone to control a TV box running Android TV or CoreELEC with Kodi. The apps use Chinese labels. The instructions below show the text to look for on screen alongside its English meaning.

## Install the apps

Both apps require Android 8.0 or later. Under **Assets** on the release page, choose the APK for each device.

| Device | APK | What it does |
| --- | --- | --- |
| Android phone | `DualSystemRemote-<version>.apk` | Controls Android TV and Kodi, manages shortcuts and shares TV screenshots |
| Android TV box | `DualSystemRemote-TV-Assistant-<version>.apk` | Syncs installed apps and icons, launches shortcuts and captures screenshots |

Open the phone APK on your phone. To install the assistant, boot the box into Android TV, copy the TV APK to a USB drive and open it with a file manager on the box. If prompted, allow that file manager to install apps. Install updates over the existing apps to keep your devices, shortcuts and pairing information.

## Pair with Android TV

1. Connect the phone and box to the same home network. The box can use Ethernet.
2. On the phone, open **设备** (Devices) and select the TV box under **附近设备** (Nearby devices). To enter its IP address manually, tap **添加设备** (Add device).
3. Tap **保存并连接** (Save and connect), then **配对** (Pair). Enter the six-character code shown on the TV and tap **确认配对** (Confirm pairing).
4. When the status shows **Android TV**, try the arrow keys to move the focus on the TV.

## Connect to CoreELEC and Kodi

In Kodi, open **Settings → Services → Control** and enable **Allow remote control via HTTP**. Note the port, username and password shown on that page. On the phone, edit the same device and enter the Kodi IP address and these HTTP credentials. The default port is 8080.

Leave the connection mode on **自动** (Automatic). After you switch operating systems, open the remote and give the box time to start its network services.

## Add shortcuts with the original app icons

1. On Android TV, open **双系统遥控助手** (TV Assistant).
2. On the phone, tap **应用快捷方式** (App shortcuts) → **从盒子选择** (Choose from box).
3. Compare the confirmation codes on the two screens. If they match, select **允许** (Allow) on the TV.
4. Pick apps on the phone to add their icons. Tap an icon to launch the app. You can edit or remove shortcuts from the shortcuts screen.

## Share a TV screenshot

1. Start Shizuku Next or a compatible Shizuku service on the box. If the box supports wireless debugging, pair it in Developer options and return to Shizuku Next to start the service. Check that the service is running. [Shizuku Next downloads](https://github.com/rushiranpise/Shizuku-Next/releases) · [Shizuku setup guide](https://shizuku.rikka.app/guide/setup/)
2. Open **双系统遥控助手** on the TV, select **启用 Shizuku 启动** (Enable Shizuku launch) and grant permission. If you previously denied it, grant the assistant access in Shizuku’s authorized apps list.
3. Pair the phone with the assistant by following the shortcut steps above. On the phone, tap **截屏分享** (Share screenshot). The first time, compare the codes and approve screenshot access on the TV.
4. Choose a destination in the Android share sheet. Screenshots are JPEGs with a maximum long edge of 1920 pixels. Protected video may appear black.

## Update from GitHub

Both apps check GitHub for updates when opened and download new versions by default. On each device, open **应用更新** (App updates) to check manually with **检查更新** (Check for updates) or turn off automatic checks. When **安装新版** (Install update) appears, select it and confirm the Android installation prompt.

## Troubleshooting

- **The box is missing from the list.** Check that the devices can reach each other on your network. Try entering the box’s current IP address manually.
- **The app list never appears.** Check that the box is running Android TV, the assistant is installed and the TV is not waiting for confirmation.
- **Screenshots stopped working after a reboot.** Check that Shizuku is running and that the assistant still has permission.
- **Kodi won’t connect.** Check the HTTP remote control switch, port and credentials in Kodi’s Control settings.
