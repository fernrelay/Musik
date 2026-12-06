# Musik

**简体中文** | [English](README.en.md)

我是一名大三学生，喜欢听歌。Musik 就是我出于爱好，在 AI 的帮助下一点点做出来的 Android 播放器。我想让找歌、整理歌单、读歌词和了解一首歌背后的故事，都能在听歌时顺手完成。

**[下载 Musik V25 安装包](https://github.com/liamtang2007/Musik/releases/download/v25/Musik-V25-Final.apk)** · Android 12 及以上 · [版本说明](https://github.com/liamtang2007/Musik/releases/tag/v25)

**AI 功能需要自备 DeepSeek API Key，调用费用由自己的 DeepSeek 账户承担。** 本地音乐播放和资料库管理可以直接使用。

## 边听边用的 AI

| 功能 | 在 Musik 里可以怎么用 |
| --- | --- |
| AI 小助手 | 在主页说「从资料库找几首适合夜读的歌，建一个叫『夜读』的歌单」。也可以指定去 QQ 音乐搜，查看找到的曲目，再把喜欢的加入播放列表。 |
| 每日歌单 | 在主页设定推荐时间，开启自动生成。哪天听到喜欢的推荐，过几天还可以在「历史歌单」按日期找回来。 |
| AI 音乐手记 | 在播放页点收藏星号左边的四角星 ✧。应用会带着歌名、歌手和专辑联网检索，把创作背景、艺人或专辑的故事写成一段手记，文末可以打开来源。手记生成后会保存在本机。 |
| 歌词比对与翻译 | 遇到缺词或同名歌曲，在歌词页发起联网比对，从候选中挑选适合当前录音的版本。应用会翻译选中的歌词，保留原文；有时间轴的版本可以跟随播放滚动。下次听时可以继续使用已保存的结果。 |

第一次使用 AI 时，打开 **设置 → AI 小助手**，粘贴自己的 DeepSeek API Key，阅读并开启「允许分享歌曲元数据」，然后点「保存」。Key 会加密保存在本机。

## 界面实拍

| 主页与每日歌单 | 正在播放《Das Beste》 | 同一首歌的 AI 音乐手记 |
| :---: | :---: | :---: |
| [<img src="screenshots/home.png" width="240" alt="Musik 主页，显示 AI 小助手、每日歌单和历史歌单入口">](screenshots/home.png) | [<img src="screenshots/now-playing.png" width="240" alt="Silbermond 的 Das Beste 播放页，歌名右侧有手记和收藏按钮">](screenshots/now-playing.png) | [<img src="screenshots/listening-note.png" width="240" alt="Das Beste 的中文音乐手记，下方列出两个可打开的资料来源">](screenshots/listening-note.png) |

我很喜欢 Silbermond 的《Das Beste》，所以选了它来演示。第二张图里点一下 ✧，就能读到第三张图里的手记。切回来时，歌还在播。

我们在界面上花了很多时间，尤其是一些截图很难讲清的小动作。在资料库往下翻时，底部 Dock 会收起，回到顶部再展开。从大封面向下拖，播放页会跟着手势收回迷你播放条。打开菜单时，播放条和 Dock 留在原位，跟页面一起变模糊。歌词换行的节奏、玻璃按钮按下去的回弹，以及浅色封面上文字和控件的对比度，也都来回调过很多次。

## 播放与资料库

- **本地音乐**可以按歌曲、艺人和专辑浏览。支持收藏、自建播放列表和自定义歌单封面。
- **QQ 音乐**可以在应用内登录、搜索和播放，账号下的歌单会显示在资料库。歌单同步时会跳过本地曲目，在线歌曲的可播放范围取决于账号和曲目授权。
- **播放页**支持同步歌词、播放队列和后台播放。可以在设置里切换深浅色、选择壁纸，分别调节玻璃透明度和背景图透明度。

## 联系与反馈

这是我边学边做的个人小项目，能测试到的设备有限，里面可能还有不少 Bug，还请多包涵。如果有想用的功能、对界面有建议，或者哪首歌在你的手机上总是播不起来，都欢迎通过 [GitHub Issues 联系我](https://github.com/liamtang2007/Musik/issues)。反馈故障时附上机型、Android 版本和复现步骤，会更容易定位。

## 从源码运行

使用 JDK 17 和 Android SDK Platform 35。用 Android Studio 打开仓库根目录，完成 Gradle 同步后运行 `app`，也可以在终端执行以下命令。

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :core-ncm:test :deepseek-client:test :qqmusic-client:test
```

在 Windows PowerShell 中使用 `./gradlew.bat`。调试 APK 位于 `app/build/outputs/apk/debug/`。默认应用 ID 为 `com.qingyin.a306player`，发布包使用 `-PmusikPreview=true`，应用 ID 为 `com.qingyin.a306player.musik`。

| 模块 | 用途 |
| --- | --- |
| `app` | Compose 界面、Room 资料库、Media3 后台播放与 AI 任务调度 |
| `core-ncm` | 本地 NCM 容器读取 |
| `qqmusic-client` | QQ 音乐账号、搜索与歌单接口 |
| `deepseek-client` | DeepSeek 请求、工具调用、歌曲资料与歌词检索 |

玻璃效果和播放器所用的开源组件见[第三方声明](THIRD-PARTY-NOTICES.md)。

## 许可证

Musik 作者拥有版权的原创代码采用 [MIT 许可证](LICENSE)，以下部分除外。

- `qqmusic-client/` 及从 QQ 上游项目移植的代码不在此 MIT 授权范围内。模块参考了 QQMusicApi 和 simple-music，两者分别声明 GPL-3.0-or-later 和 GPL-3.0-only。具体版本和用途见[第三方声明](THIRD-PARTY-NOTICES.md#qq-music-client)。
- 第三方组件及其改编代码保留各自的许可证，包括采用 Apache-2.0 的液态玻璃组件。专辑封面、歌词、商标及截图中出现的第三方素材由各自权利人享有权利。
