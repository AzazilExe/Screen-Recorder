# Screen Recorder (`com.screenrecorder`) — Ultra-Minimal HEVC + AMR-NB

Versi ultra-ringkas menggunakan **`MediaMuxer` bawaan Android** (`.mp4`) dengan **HEVC HW + AMR-NB**:
- **Trigger**: buka app ke-1 -> mulai rekam; buka app ke-2 -> berhenti rekam; plus tombol **Control Center (Quick Settings Tile)**.
- **Output**: `.mp4` (**H.265/HEVC** HW VBR `w * h * fps / 64`, keyframe 5 detik + **AMR-NB** `audio/3gpp` 8 kHz mono 12.2 kbps audio internal) di `Movies/ScreenRecorder`.
- **Kompatibel penuh**: memakai `MediaMuxer` native tanpa muxer kustom, lengkap dengan `signalEndOfInputStream()` saat stop.
- **APK**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan icon XML (signed v2/v3 tanpa `META-INF`), dengan warning otomatis jika `classes.dex > 10 KB`.
