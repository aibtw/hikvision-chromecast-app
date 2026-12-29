# hikvision-chromecast-app

Native Java Android TV app for local Hikvision NVR live viewing and recorded playback. Read README.md and docs/DEVELOPMENT.md. Keep work scoped to the camera app.

## Project conventions

- Use project-relative paths in documentation; no developer home paths, personal device identifiers, network addresses or setup transcripts.
- Keep local settings in ignored `.env`; use `.env.example` for blank public defaults. The APK must not embed desktop environment values.
- `.private/`, `.tools/`, `qa/`, build outputs and keys stay private. Never print credentials, authenticated stream URLs or raw private device XML. Do not publish remote repositories unless requested.
- Use an explicit ADB target with `-s`; `tools/adb.sh` supplies project-local keys. Verify the intended device before installation. Never assume an old IP/port remains valid.
- Preserve application ID `home.tv.cameras`, Keystore alias `camera-tv-recorder` and existing signing keys for compatible upgrades. Keep the Arabic label الكاميرات.

## Implementation invariants

- Native login is the normal setup/recovery flow. Encrypt saved settings. Preserve login during ordinary updates; distinguish authentication failures from temporary outages.
- Keep nine cameras per page, clear remote focus, Arabic RTL menus and live-camera switching with left/right while video is focused.
- Grid substreams use software decoding, one decoder thread per stream; a selected main stream prefers hardware decoding. Do not allocate nine hardware decoders.
- Detach video surfaces on the UI thread. Potentially blocking VLC play/stop/release operations belong on the ordered background queue, with old-player teardown before new playback. Release players on screen changes and pause.
- Recorder operations are read-only: ISAPI GETs, recording-search POSTs and RTSP playback. Do not change recorder configuration, users, clocks, schedules or unrelated TV settings.
- Keep recorder timestamp conversion at the protocol boundary and internal times as instants. Do not assume every firmware uses the same wire-time convention.
- Do not claim native 4K rendering based only on stream resolution or HDMI mode. The current rendering limitation is documented in README.md.

## Verification

After app changes run `bash build.sh :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Run `python3 -m unittest discover -s tools/tests` after local-tool changes. Playback, navigation and rendering changes also require hardware verification; protocol tests alone cannot establish those behaviors.
