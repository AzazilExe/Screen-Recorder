# Screen Recorder (`com.screenrecorder`) — Ultra-Minimal HEVC + xHE-AAC/HE-AAC

Versi ultra-ringkas menggunakan **`MediaMuxer` bawaan Android** (`.mp4`):
- **Trigger**: buka app ke-1 -> mulai rekam; buka app ke-2 -> berhenti rekam; plus tombol **Control Center (Quick Settings Tile)**.
- **Output**: `.mp4` (**H.265/HEVC** HW VBR `w * h * fps / 64`, keyframe 5 detik + **audio `audio/mp4a-latm` 48 kbps 48 kHz stereo** — mencoba profile **xHE-AAC (42)** lebih dulu dan otomatis fallback ke **HE-AAC (5)** jika perangkat belum mendukung) di `Movies/ScreenRecorder`.
- **APK**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan icon XML (signed v2/v3 tanpa `META-INF`), dengan warning otomatis jika `classes.dex > 10 KB`.
