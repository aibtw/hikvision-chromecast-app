# Development

The app is native Java with Android Views, built using Gradle and the Android Gradle Plugin. Video playback uses libVLC. Runtime camera access goes directly from the TV to the local NVR; desktop tools are optional development utilities.

## Build from a fresh Linux checkout

The tool bootstrap targets Linux x86-64 and requires Python 3.12+ with normal ZIP/tar support. It downloads a JDK, Gradle and Android command-line tools into ignored `.tools/`, verifying download checksums.

```bash
python3 tools/bootstrap.py
export JAVA_HOME="$PWD/.tools/jdk"
export ANDROID_HOME="$PWD/.tools/android-sdk"
export ANDROID_USER_HOME="$PWD/.tools/android-user"
```

Review and accept Google's SDK licenses interactively, then install the SDK packages:

```bash
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" --licenses
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" "platforms;android-36" "platform-tools"
bash build.sh :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
python3 -m unittest discover -s tools/tests
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Build tools and dependencies need internet during preparation; camera viewing uses LAN only. `build.sh` supplies project-local SDK/JDK, Android user-home and Gradle cache paths.

Toolchain: JDK 21, Gradle 8.13, AGP 8.13.2, Java 17 source compatibility, compile SDK 36 and minimum/target API 34. The project builds development APKs for direct installation. Follow [Installation](INSTALL.md) to deploy.

## Source map

| Source | Responsibility |
| --- | --- |
| `MainActivity.java` | Native Arabic UI, focus/navigation, live grid, recordings and player lifecycle |
| `NvrClient.java` | HTTP Digest, safe XML, channel discovery, recording search and RTSP addresses |
| `SettingsStore.java` | AES-GCM settings encryption backed by Android Keystore |
| `CameraOrder.java` | Online-channel filtering, sorting and adjacent-camera selection |
| `app/src/main/res/` | Arabic strings, theme and TV icons |
| `app/src/test/` | JVM protocol and navigation tests |
| `tools/` | Toolchain bootstrap, installation, local configuration and screen preview |

The grid opens low-resolution substreams with software decoding, one decoder thread per stream. Full-screen main streams prefer hardware decoding. Surface detachment stays on the UI thread; native player play/stop/release runs on one background queue. New playback follows old-player teardown. Keep these constraints: concurrent hardware previews can exhaust decoder resources, and native stop can block long enough to freeze the UI.

Main-stream RTSP uses a 4 MB frame buffer to accommodate large keyframes. The current rendering path can still downscale before display; selecting a main stream does not establish native 4K output.

## Recorder integration

| Operation | Interface |
| --- | --- |
| Identify recorder | GET `/ISAPI/System/deviceInfo` |
| Discover streams | GET `/ISAPI/Streaming/channels` |
| Read channel status | GET `/ISAPI/ContentMgmt/InputProxy/channels/status` |
| Search existing recordings | POST `/ISAPI/ContentMgmt/search` |
| Live video | RTSP `/Streaming/Channels/{channel*100+stream}` |
| Recording playback | RTSP address returned by the search response |

Main stream number is 1, substream number is 2. ISAPI uses HTTP Digest authentication; libVLC receives authenticated RTSP URLs without logging them. HTTP Digest authenticates requests but does not encrypt HTTP video/control traffic. Use a trusted local network.

Search POSTs contain query XML and do not modify recordings. Returned playback URLs retain their path/query, with the host pinned to the configured recorder. Recording jumps reconnect at a new start time when native seeking is unavailable.

The UI timezone comes from saved settings or the TV's default timezone. The current client translates local wall time with a literal `Z` at the protocol boundary; firmware using true UTC needs the client's wire zone set to UTC independently of the display timezone. Internal playback timestamps remain real instants.

References: [Hikvision RTSP stream format](https://supportusa.hikvision.com/a/solutions/articles/17000129064), [Hikvision ISAPI recording search](https://www.hikvisioneurope.com/eu/portal/portal/Technology%20Partner%20Program/03-How%20to/How%20to%20search%20and%20download%20the%20video%20file%20from%20NVR%20via%20ISAPI.pdf), [libVLC Android bindings](https://code.videolan.org/videolan/libvlcjni).

## Local tools and private data

Copy `.env.example` to `.env` to set an optional `ADB_DEVICE` and installer identity check. Process environment variables override the file; `--device` overrides both. The parser treats settings as data and does not execute shell expressions. No environment settings are compiled into the app. NVR credentials are entered on the TV and stored encrypted; normal installation never imports desktop credentials.

Use `python3 tools/preview.py` for the loopback-only screenshot preview, or add `--snapshot qa/screen.png` for a single frame. Both require an authorized ADB connection. Images may contain private footage; `qa/` is ignored.

Preserve application ID `home.tv.cameras`, Keystore alias `camera-tv-recorder` and your original signing key for upgrades. The isolated debug key is `.tools/android-user/debug.keystore`; do not share it. `.env`, `.private/`, `.tools/`, build outputs, keys and camera captures must remain outside source control. Do not upload the whole working directory.

## Verification

JVM tests cover Digest authentication, XML safety, recording parsing/pagination, URL escaping/host pinning, stream IDs, timestamp conversion and camera navigation. Local-tool tests cover environment parsing and overrides. Hardware testing is required for actual decoding, remote focus, playback, credential recovery and rendering quality.

For credential-free playback counters, use:

```bash
bash tools/adb.sh -s TV_IP:DEBUG_PORT shell dumpsys activity home.tv.cameras
```

Look for `CameraPlayback` / `CameraPlayer`. Counters distinguish connecting from decoded/displayed frames. Keep raw logs and screenshots private because third-party player diagnostics may contain sensitive connection details.
