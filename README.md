# Screen Recorder (`com.screenrecorder`) — Ultra-Minimal AV1 + Opus

Versi paling ringkas (pure Kotlin, tanpa `WebmMuxer.kt` terpisah, tanpa `ByteArrayOutputStream` / `FileChannel`):
- **Muxer WebM statis** langsung di `ScreenRecordService.kt` (`V_AV1` + `A_OPUS` streaming *unknown size* `Segment`/`Cluster`, buffer reusable).
- **Trigger**: buka app ke-1 -> mulai rekam; buka app ke-2 -> berhenti rekam; plus tombol **Control Center (Quick Settings Tile)**.
- **Output**: `.webm` (**AV1** `video/av01` VBR `w * h * fps / 64`, keyframe 5 detik + **Opus** `audio/opus` 64 kbps 48 kHz audio internal) di `Movies/ScreenRecorder`.
- **Auto & Anti-Crash**: resolusi fisik penuh otomatis disejajarkan ke `widthAlignment`/`heightAlignment` encoder, FPS mengikuti *refresh rate* layar, timestamp video & audio masing-masing dinormalisasi dari 0 ms.
- **APK**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan icon XML (signed v2/v3 tanpa `META-INF`), dengan warning otomatis jika `classes.dex > 10 KB`.
