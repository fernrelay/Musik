# Musik

Musik 是一款 Android 音乐播放器，从索尼 Walkman NW-A306 上的听歌体验起步。首页、资料库、搜索与设置共享一条迷你播放器。点开封面可以看同步歌词、调整队列，或阅读当前曲目的 AI 音乐手记。

## 听歌与找歌

- **资料库**支持本地音乐、专辑、收藏和自建播放列表。登录 QQ 音乐后可访问账号歌单。
- **搜索**可切换 QQ 音乐、资料库和酷狗音乐。酷狗单曲搜索和播放在 Musik 内完成，可将歌曲加入队列。公开曲库直连酷狗移动接口，无需另设服务。可播放范围取决于酷狗返回的授权结果。
- **酷狗个人歌单**在「设置 → 酷狗音乐账号」输入手机号和短信验证码，或用酷狗音乐 App 扫码。登录后，可在「资料库 → 播放列表 → 酷狗音乐歌单」浏览、筛选并播放歌曲。账号会话通过 Android Keystore 加密保存。手机直接使用 [kugou_api](https://pub.dev/packages/kugou_api) 连接酷狗。
- **AI 小助手**使用用户自行配置的 DeepSeek 服务，根据文字指令查歌、整理歌单。音乐手记可查找歌曲背景并列出来源，歌词功能可比对版本和翻译。
- **新手引导**在全新安装后首次打开时显示。在「设置 → 关于 Musik → 查看新手引导」可再次打开。

## 从源码运行

需要 JDK 17、Dart SDK 3.11.4、Android SDK Platform 35 和 Android 12 或更新版本的设备。用 Android Studio 打开仓库根目录，等待 Gradle 同步，然后运行 app 配置。也可以在已配置 Android SDK 的终端中运行：

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :core-ncm:test :deepseek-client:test :qqmusic-client:test
```

将 `dart` 加到 PATH，或通过 `-PdartExecutable=绝对路径` 指定 Dart。Gradle 会按照 `kugou-client/pubspec.lock` 构建应用内酷狗客户端。

Windows PowerShell 中使用 `./gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/`。默认应用 ID 是 `com.qingyin.a306player`，添加 `-PmusikPreview=true` 可构建 ID 为 `com.qingyin.a306player.musik` 的版本。覆盖安装要求签名一致。

## 模块

| 模块 | 职责 |
| --- | --- |
| app | Compose 界面、Room 资料库、Media3 后台播放和 AI 任务 |
| core-ncm | 本地 NCM 容器读取 |
| qqmusic-client | QQ 音乐搜索、账号及歌单接口客户端 |
| deepseek-client | DeepSeek 请求和工具调用 |

DeepSeek Key 和音乐账号由使用者在应用设置中配置。第三方组件和设计参考见 [第三方声明](THIRD-PARTY-NOTICES.md)。
