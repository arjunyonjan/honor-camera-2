# TODO — Honor Camera 2

## Verify on device (foreground, 1 min)
- [ ] Preview not stretched (v1.5.1+ center-crop / v1.6.0 cover-fit)
- [ ] Record: file appears in Gallery (DCIM/Camera), plays with sound
- [ ] 0.7 <-> 1x lens swap while recording keeps one continuous file
- [ ] Pinch zoom crossing lenses, EV slider, EIS chip, pause/resume, timer countdown
- [ ] HEVC chip records playable file
- [ ] EIS: `EIS echo=` line in result.txt; auto-drop toast at 60fps if HAL ignores EIS

## Enhancements backlog
- [ ] Slow-motion (720p120/240) — needs high-speed constrained session
- [ ] Timelapse mode
- [ ] Flip front/back mid-recording as a new segment (recorder restart)
- [ ] Audio: mic select (front/rear), wind-noise reduction, audio zoom with focal length
- [ ] In-app gallery viewer on thumbnail tap (currently opens system gallery)
- [ ] Signed release build + version bump automation

## Blocked by hardware/vendor (won't fix)
- 4K60 — HAL dies at frame ~9-16 at any bitrate/codec (proven). 2K60 is the ceiling.
- HDR video — Honor vendor-private session params only, no public Camera2 API.
- Optical stabilization — no OIS hardware; EIS toggle provided.
- AE spot metering at tap — HAL reports maxRegionsAe=0 (AF region works).
