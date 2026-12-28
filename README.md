# Screen Recorder (`com.screenrecorder`) — Pure Kotlin `.mkv` (HEVC HW + Opus)

Aplikasi screen recorder Android **Pure Kotlin** tanpa library pihak ketiga, menggunakan **muxer Matroska (`.mkv`)** langsung di dalam `ScreenRecordService.kt` untuk menggabungkan **HEVC (hardware encoder)** dan **Opus (48 kHz stereo internal audio)**:
- **Trigger**: buka app ke-1 -> mulai rekam; buka app ke-2 -> berhenti rekam; plus tombol **Control Center (Quick Settings Tile)**.
- **Output**: `.mkv` (`V_MPEGH/ISO/HEVC` VBR `w * h * fps / 64` + `A_OPUS` 64 kbps 48 kHz stereo) di `Movies/ScreenRecorder`.
- **Kompatibel penuh**: mengonversi `csd-0` Annex-B ke record `hvcC` asli serta mengubah setiap frame video ke format *4-byte length-prefixed NALU* + `signalEndOfInputStream()` saat stop.
- **APK**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan icon XML (signed v2/v3 tanpa `META-INF`), dengan warning otomatis jika `classes.dex > 10 KB`.
