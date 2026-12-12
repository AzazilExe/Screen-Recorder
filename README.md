# Screen Recorder (`com.screenrecorder`)

Aplikasi screen recorder Android murni **Pure Kotlin** tanpa UI dan tanpa logic tambahan:
- **Klik ikon aplikasi**: langsung mulai merekam (muncul prompt izin sistem) atau langsung menghentikan rekaman jika sedang aktif, tanpa membuka jendela aplikasi.
- **Control Center (Quick Settings Tile)**: mendukung tombol **Screen Recorder** langsung dari panel Control Center / Quick Settings Android.
- **Ikon**: menggunakan vector drawable `res/drawable/screen_record.xml` untuk ikon aplikasi, Control Center, dan notifikasi.
- **APK Ultra-Minimal**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan `res/drawable/screen_record.xml` (ditandatangani APK Signature Scheme v2/v3 tanpa file `META-INF`).
- **Pengecekan ukuran `classes.dex`**: GitHub Actions otomatis memeriksa ukuran `classes.dex` terhadap batas 10 KB (10240 bytes); jika melebihi batas, muncul **warning** tanpa membatalkan upload APK.

## Cara Build Otomatis di GitHub

```bash
git init
git add .
git commit -m "Initial commit: Screen Recorder"
git branch -M main
git remote add origin https://github.com/<USERNAME>/<REPO>.git
git push -u origin main
```

Setelah push, buka tab **Actions** -> **Auto Build Screen Recorder APK** -> unduh artifact `ScreenRecorder-APK`.
