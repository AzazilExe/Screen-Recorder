# Pure Screen Recorder (Kotlin)

Aplikasi screen recorder Android murni menggunakan kode **Pure Kotlin** + **Android SDK** tanpa library pihak ketiga dan tanpa logic tambahan (tanpa login, tanpa watermark, tanpa pengaturan/filter). Langsung merekam layar apa adanya dalam format `.mp4` ke folder `Movies/ScreenRecorder`.

## Cara Auto-Build APK via GitHub Actions

1. Ekstrak folder ini lalu inisialisasi Git dan push ke repositori GitHub Anda:
   ```bash
   git init
   git add .
   git commit -m "Initial commit: pure kotlin screen recorder"
   git branch -M main
   git remote add origin https://github.com/<USERNAME>/<REPO>.git
   git push -u origin main
   ```
2. Setiap kali Anda melakukan `commit` dan `push` ke branch `main` atau `master`, GitHub Actions (`.github/workflows/android-build.yml`) akan otomatis menjalankan build APK.
3. Buka tab **Actions** di repositori GitHub Anda, pilih workflow **Auto Build Android APK**, lalu unduh file `pure-screen-recorder-debug-apk`.

## Spesifikasi Teknis
- **Bahasa**: 100% Kotlin (source + Gradle Kotlin DSL `.kts`)
- **Min SDK**: Android 10 (API 29) — menyimpan langsung via `MediaStore` tanpa perlu izin penyimpanan manual
- **Target / Compile SDK**: Android 14 (API 34) — mendukung `FOREGROUND_SERVICE_MEDIA_PROJECTION` dan `MediaProjection.Callback`
- **Output**: `Movies/ScreenRecorder/screen_<timestamp>.mp4` (H.264, 30fps, resolusi asli layar)
