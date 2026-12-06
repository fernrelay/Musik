# Musik

[简体中文](README.md) | **English**

I’m a third-year university student who loves music. I built Musik for Android in my spare time, with help from AI. I wanted to be able to find a song, put together a playlist, read the lyrics, or learn the story behind a recording while it’s still playing.

**[Download Musik V25 for Android](https://github.com/liamtang2007/Musik/releases/download/v25/Musik-V25-Final.apk)** · Android 12 or later · [Release notes](https://github.com/liamtang2007/Musik/releases/tag/v25)

**The AI features use your own DeepSeek API key. DeepSeek bills usage to your account.** You can play local files and manage your library without a key.

## AI while you listen

| Feature | What you can do |
| --- | --- |
| AI assistant | Try “Find a few songs in my library for late-night reading and make a playlist called Night Reading.” You can also ask the assistant to search QQ Music, review the results, and add the tracks you like. |
| Daily playlists | Pick a time on the Home screen and turn on automatic recommendations. If you remember a song you heard a few days ago, open your playlist history and browse by date. |
| Listening notes | On the Now Playing screen, tap the four-pointed star ✧ just left of the favorite button. Musik searches the web using the song title, artist, and album, then writes a short note about the recording, the artist, or the album. You can open the sources and return to the saved note later. |
| Lyric matching and translation | When lyrics are missing or several songs share a title, search from the lyrics screen and choose the version that matches your recording. Musik saves the original lyrics alongside a Chinese translation. If the version you pick has timestamps, the words scroll with the music. |

To set up AI, open **Settings (设置) → AI assistant (AI 小助手)** and paste your DeepSeek API key. Review the option to share song metadata (允许分享歌曲元数据), enable it, and tap Save (保存). Musik stores the key encrypted on your device.

## Screenshots

| Home and daily playlists | Now Playing · *Das Beste* | Listening note for the same song |
| :---: | :---: | :---: |
| [<img src="screenshots/home.png" width="240" alt="Musik Home with the AI assistant, daily playlist, and playlist history">](screenshots/home.png) | [<img src="screenshots/now-playing.png" width="240" alt="Das Beste by Silbermond, with the listening note and favorite buttons beside the title">](screenshots/now-playing.png) | [<img src="screenshots/listening-note.png" width="240" alt="A Chinese listening note for Das Beste with two sources beneath it">](screenshots/listening-note.png) |

I picked Silbermond’s “Das Beste” for these screenshots because it’s a favorite of mine. Tap ✧ in the middle screenshot to open the note on the right. The music keeps playing while you read.

We spent a lot of time on details that are hard to see in a still image. Scroll down through the library and the dock tucks away. It expands again when you reach the top. Drag down on the album cover and the player follows your finger back to the mini player. Open a menu and the playback bar and dock stay in place as the background blurs. We also spent time tuning how one lyric line gives way to the next, how the glass buttons spring back after a tap, and how well the controls stand out against pale album covers.

## Playback and library

- **Local music.** Browse by song, artist, or album. Mark favorites, make playlists, and choose your own playlist covers.
- **QQ Music.** Sign in, search, and play tracks inside Musik. Your QQ Music playlists appear in the library. Playlist sync skips local tracks. Streaming availability depends on your account and the rights for each track.
- **Now Playing.** Follow synced lyrics, manage the queue, and keep listening in the background. Settings include light and dark themes, wallpapers, and separate opacity controls for the glass and the background image.

## Feedback

This is a personal project I’m learning from as I go. I only have a few devices to test on, so thanks for bearing with the bugs. If a song won’t play on your phone, a control feels awkward, or there’s a feature you’d love to use, I’d like to hear about it. For bugs, your phone model, Android version, and the steps that triggered the problem all help me track it down. [Get in touch on GitHub Issues](https://github.com/liamtang2007/Musik/issues)

## Build from source

Use JDK 17 and Android SDK Platform 35. Open the repository root in Android Studio, sync Gradle, and run the `app` configuration. To build and test from the command line, run

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :core-ncm:test :deepseek-client:test :qqmusic-client:test
```

In Windows PowerShell, use `./gradlew.bat`. The debug APK is written to `app/build/outputs/apk/debug/`. The default application ID is `com.qingyin.a306player`. The published APK uses `-PmusikPreview=true`, which gives it the ID `com.qingyin.a306player.musik`.

| Module | Purpose |
| --- | --- |
| `app` | Compose UI, the Room music library, Media3 background playback, and AI task scheduling |
| `core-ncm` | Reading local NCM containers |
| `qqmusic-client` | QQ Music accounts, search, and playlists |
| `deepseek-client` | DeepSeek requests, tool calls, and research for listening notes and lyrics |

For the open-source components behind the glass effects and the player, see the [third-party notices](THIRD-PARTY-NOTICES.md).

## License

The [MIT License](LICENSE) covers original code copyrighted by the Musik contributors, with the following exclusions.

- The `qqmusic-client/` module and code ported from its upstream projects are outside this MIT grant. The module draws on QQMusicApi (GPL-3.0-or-later) and simple-music (GPL-3.0-only). See the [third-party notices](THIRD-PARTY-NOTICES.md#qq-music-client) for the revisions and their uses.
- Third-party components and adaptations retain their respective licenses, including the Apache-2.0 glass components. Album artwork, lyrics, trademarks, and third-party material shown in screenshots remain the property of their respective rights holders.
