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

## تحديث: الجودات والأحجام

- بعد لصق/فتح/مشاركة رابط، التطبيق بيجيب قايمة الجودات المتاحة فعلاً للفيديو **بحجم كل جودة** (علامة `~` معناها حجم تقريبي). زر 🔄 بيجيبها تاني للرابط الحالي.
- الجودة المختارة بتتنفذ **بالظبط**: التنزيل بيستخدم رقم الفورمات نفسه، والتشغيل بيستخدم رابط الفورمات نفسه (مفيش رجوع تلقائي لجودة تانية).
- لو الجودة صورة منفصلة عن الصوت (زي يوتيوب) بيتشغّل المساران مع بعض ومتزامنين، وتظبيط التأخير بيشتغل برضه.
- روابط البث بتنتهي بعد كام ساعة؛ لو التشغيل فشل اضغط 🔄 وجرّب تاني.
- الشريط اللي فوق ليه زرار **▲ إخفاء الشريط**، ولما يتخفي بيفضل زرار صغير ▼ فوق على اليمين لإظهاره.

## تحديث: واجهة جديدة وحجم أصغر

- الواجهة اتعملت من الأول بشكل خفيف (من غير مكتبة Material). زرار 🎨 في الشريط العلوي بيفتح تخصيص الألوان: لون التطبيق + الخلفية (ألوان جاهزة أو كود HEX)، وبيتحفظ.
- الحجم: بقى APK منفصل لكل نوع معالج بدل APK واحد فيه كل الأنواع (`arm64-v8a` لمعظم الموبايلات الحديثة، `armeabi-v7a` للقديمة). نزّل ملف الـ arm64 غالباً.
