# Honor Camera 2

Video-only stock-style camera for Honor 90 (`com.honor.camera2`), built with Camera2.

- Modes: video recording only (2K60 proven; 4K30 / FHD60 selectable)
- Quality toggles: tap RES / FPS labels to cycle (4K auto-drops to 2K at 60fps — hardware limit)
- Zoom pill `0.7 · 1x · 2x`: 0.7x is the physical ultra-wide lens (switches camera id mid-stream,
  also works **while recording**, like stock). Honor's logical multi-cam ids deliver no frames
  to third-party apps, so lenses are verified by an actual frame probe at startup.
- EIS video stabilization toggle (`EIS` chip, this device has no OIS); HAL echo-verified, auto-drops 60→30fps if the HAL ignores EIS at 60
- Pause/resume while recording; front preview mirrored like stock
- HEVC/H.264 chip (HEVC at 0.6x bitrate, auto-fallback), self-timer chip (3s/10s, tap shutter to cancel)
- Long-press preview = AE/AF lock, tap unlocks
- Stock-style SFX: record start/stop beeps, AF-lock beep, countdown ticks, soft UI taps
- Tap-to-focus with focus ring

Build (Helios lane): `./gradlew assembleDebug` with `JAVA_HOME=/home/arjun/jdk-17.0.21+9`,
`sdk.dir=/home/arjun/sdk/android-sdk` in `local.properties` (git-ignored).
