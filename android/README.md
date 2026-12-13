# MenoPreview Android

Android (11+) version of MenoPreview: the phone runs an FTP server, the camera uploads over WiFi or the
phone's hotspot, and photos are previewed live. User guide (Indonesian): [PANDUAN-ANDROID.md](PANDUAN-ANDROID.md).

## Why native Kotlin instead of the Tauri Android target
The desktop app's Rust core is small, while the Android-specific parts (foreground service, WiFi/wake locks,
storage permission, notification, hotspot IP) are all Android APIs. A native app avoids the NDK/Rust
cross-compile and JNI glue, and the APK is under 1 MB. What was reused from desktop:
- **UI**: the same HTML/JS/CSS design, adapted for touch (`app/src/main/assets/ui`), hosted in a WebView.
- **Logic**: ported 1:1 from `library.rs` / `media.rs` (RAW embedded-JPEG extraction, upload-complete
  check, RAW+JPEG pairing, EXIF incl. CR3 CMT boxes) and the libunftp wildcard-NLST patch the Canon R5 needs.

## Layout
- `app/src/main/java/com/menopreview/core/`: platform-free core (FTP server, library, media, EXIF, JSON). Unit-testable on the JVM.
- `app/src/main/java/com/menopreview/app/`: Android shell (`MainActivity` WebView + JS bridge, `FtpService`
  foreground service, `Engine` state, `AndroidImages` thumbnails).
- No AndroidX or third-party dependencies.

## Build
- Android Studio: open the folder, run. Or `./gradlew assembleDebug` → `app/build/outputs/apk/debug/`.
- GitHub Actions: `.github/workflows/android.yml` builds the debug APK on every push.
- `build-local.sh`: builds an APK without Gradle (aapt + kotlinc 1.9 + dx + apksigner); used to produce the
  shipped debug APK in an environment without the Google Maven repository.

Defaults: port 2121 (Android forbids <1024), user `camera` / pass `1234`, passive ports 50000-50100.
Photos go to `Pictures/MenoPreview/YYYY-MM-DD` when "All files access" is granted, otherwise to the app's own folder.
