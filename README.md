# Screen Recorder (`com.screenrecorder`) — Ultra-Minimal HEVC + HE-AAC v2 (PS)

Versi ultra-ringkas menggunakan **`MediaMuxer` bawaan Android** (`.mp4`):
- **Trigger**: buka app ke-1 -> mulai rekam; buka app ke-2 -> berhenti rekam; plus tombol **Control Center (Quick Settings Tile)**.
- **Output**: `.mp4` (**H.265/HEVC** HW VBR `w * h * fps / 64`, keyframe 5 detik + **`audio/mp4a-latm` profil `AACObjectHE_PS` (29)**, 32 kbps 48 kHz stereo, fallback otomatis ke `AACObjectHE` (5) jika ditolak) di `Movies/ScreenRecorder`.
- **APK**: hanya berisi `AndroidManifest.xml`, `classes.dex`, `resources.arsc`, dan icon XML (signed v2/v3 tanpa `META-INF`), dengan warning otomatis jika `classes.dex > 10 KB`.
