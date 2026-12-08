# AV Sync Player — local downloader edition

This revision adds an on-device downloader engine (yt-dlp + FFmpeg) so the app does not need a separately hosted API or a `10.0.2.2:8000` server.

## Build

The existing GitHub Actions workflow builds `app-debug.apk` on every push. Push the contents of this folder to the root of your repository, then open **Actions** and download the `AvSyncPlayer-apk` artifact after a successful run.

## Download use

1. Paste a supported public video URL into the URL field.
2. Choose a maximum resolution (the source may offer a lower one).
3. Tap **تنزيل الفيديو**.
4. Files are saved under the app-specific external Downloads directory (`Android/data/com.example.avsync/files/Download`).

The selected resolution is a ceiling, not a guarantee that the source has that exact resolution. The extractor only works when the source makes the media available to the device. Private, login-required, DRM-protected, removed, or otherwise restricted videos will not download. Do not use it to download content without permission.

## Important

- This project uses `youtubedl-android` and its FFmpeg package (GPL-3.0). If you distribute modified APKs, comply with the library's GPL-3.0 license and source-code obligations.
- The app still includes the original WebView player and audio/video synchronization controls.
- This source archive has not been built in this environment because Android Gradle tooling is not installed here. GitHub Actions is expected to perform the build; fix any compiler/API issues reported by Actions before installing the APK.
- Facebook extraction is not guaranteed. Test with a public video you own or have permission to save; Facebook may change its page protections at any time.
