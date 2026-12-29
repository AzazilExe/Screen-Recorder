# Screen Recorder 1.2

Proyek Java untuk Android 11 ke atas, paket `com.screenrecorder`. Build langsung dari source menggunakan Android SDK dan JDK 21. Tidak memerlukan Gradle atau APK lama.

## Build otomatis di GitHub

1. Ekstrak ZIP. Masukkan seluruh isinya ke root repository, termasuk folder tersembunyi `.github/workflows/`. Pastikan `AndroidManifest.xml` dan `build.sh` ada di root. Mengunggah ZIP saja tidak mengaktifkan workflow.
2. Push ke GitHub. Setiap push menjalankan **Actions → Build Screen Recorder**. Untuk menjalankan manual pilih **Run workflow**.
3. Buka run yang selesai, unduh **Artifacts → Screen-Recorder**, lalu ekstrak APK.

## Tanda tangan

Tanpa secret, setiap run membuat kunci uji sementara yang berbeda. Untuk update tanpa uninstall, gunakan keystore yang sama di setiap build. APK yang sudah terpasang juga harus memiliki tanda tangan yang sama.

Di **Settings → Secrets and variables → Actions → New repository secret**, simpan nilai berikut.

| Secret | Isi |
| --- | --- |
| KEYSTORE_BASE64 | Isi file keystore dalam Base64. Di Linux atau Termux jalankan `base64 -w 0 release.jks` secara lokal. |
| STORE_PASSWORD | Password keystore |
| KEY_ALIAS | Alias kunci |
| KEY_PASSWORD | Password kunci. Kosongkan jika sama dengan STORE_PASSWORD. |

Jangan commit keystore, Base64, atau password. APK hanya berisi sertifikat publik. Untuk update dari APK unggahan, gunakan kunci asli dengan sidik jari SHA-256 `a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc`. Gunakan repository dengan akses push terbatas bila memakai secret penandatanganan.

## Build lokal

Siapkan Linux, Python 3, JDK 21, dan ANDROID_HOME yang mengarah ke Android SDK.

```bash
sdkmanager "platforms;android-35" "build-tools;35.0.0"
bash build.sh
```

Hasilnya ada di `dist/Screen-Recorder_1.2.apk`. Ubah versionName dan naikkan versionCode di AndroidManifest.xml untuk versi baru. Nama file mengikuti versionName.

## Isi proyek

- `src/Capture.java` merekam layar dan audio internal.
- `src/Toggle.java` menangani izin dan tombol launcher.
- `src/Quick.java` menangani tile Control Center.
- `res/drawable/record.xml` adalah ikon hitam tunggal. `package_apk.py` memadatkan lokasinya menjadi `.xml` di dalam APK seperti berkas unggahan. Pertahankan nama file sumber ini.
- Manifest menggunakan minSdk 30 dan targetSdk 30. Compile SDK tetap 35. Pada Android 13 ke atas, channel notifikasi dibuat saat aplikasi dibuka agar Android dapat menampilkan dialog notifikasi. Android menentukan urutan dialog. Penolakan notifikasi tidak membatalkan izin audio. Izin audio internal dan persetujuan perekaman layar tetap diperlukan.
