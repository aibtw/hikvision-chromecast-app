> **Disclaimer** — An AI agent built this app. No human has verified the code. I take no responsibility for its use.

# hikvision-chromecast-app

An Arabic Hikvision camera viewer for **Google TV Streamer and Chromecast with Google TV**. The native Android TV app connects directly to a local NVR for live video and playback of existing recordings. No cloud account or computer server is needed.

## Table of contents

- [Preview](#preview)
- [Features](#features)
- [Requirements](#requirements)
- [Build and install](#build-and-install)
- [Using the remote](#using-the-remote)
- [Local development settings](#local-development-settings)
- [Limitations](#limitations)
- [Dependencies](#dependencies)
- [License](#license)

## Preview

![Arabic live view with nine camera tiles and a yellow focus outline on the first camera](docs/images/live-view.png)

*The app’s live grid uses AI-generated sample images in this preview. No real camera footage appears here.*

## Features

- Nine live cameras in a 3×3 grid, with additional pages for more cameras.
- Full-screen main-stream viewing; left/right switches cameras.
- Recording search by camera and date, with today, yesterday and five-minute replay shortcuts.
- Pause/resume and ±30-second recording jumps.
- Arabic menus, a clear focus outline and TV remote navigation.
- Native NVR login, saved in encrypted Android Keystore-backed storage.

## Requirements

Android 14/API 34 or newer and a Hikvision NVR reachable on the same LAN, with local-account permissions for live viewing and playback. The login currently accepts an IPv4 address, using HTTP 80 and RTSP 554. Recording times use the TV's timezone on new installations; set that correctly before setup.

Tested on Google TV Streamer with a Hikvision NVR. Other compatible Android TV devices and recorder firmware need testing. Casting-only Chromecast devices cannot run this APK.

## Build and install

Follow [Development](docs/DEVELOPMENT.md) to prepare the build tools, then run:

```bash
bash build.sh :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
python3 tools/provision.py --device TV_IP:DEBUG_PORT
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. See [Installation](docs/INSTALL.md) for ADB pairing, installation from another computer and updates.

Open **الكاميرات** on the TV and enter the NVR's address and local username/password. Hik-Connect cloud credentials may differ. The app works independently of the development computer after installation.

## Using the remote

| Screen | Controls |
| --- | --- |
| Live grid | Arrows select; OK opens a camera; السابق / التالي change page. |
| Full-screen live | Left/right switch cameras; Down reaches buttons; Up returns to video; Back returns to the grid. |
| Recordings | Choose التسجيلات, a camera and date, then عرض التسجيلات. Open a segment to play it. |
| Recording player | Use the pause/play and ±30-second buttons; Back returns to the list. |

Use **الاتصال** to change the recorder login. Missing or unreadable credentials show the login screen again. The viewer does not change recorder settings or create/delete recordings.

## Local development settings

Optionally copy `.env.example` to `.env` and set the current ADB endpoint. The installer and desktop preview read it; explicit `--device` overrides it. `.env` is ignored and never compiled into the APK. Recorder credentials belong in the TV login screen.

```bash
cp .env.example .env
python3 tools/preview.py --device TV_IP:DEBUG_PORT
```

The optional read-only TV screen preview runs at http://127.0.0.1:8766/ through an authorized ADB connection.

## Limitations

- Native 4K detail is not currently preserved by the video rendering path, even when the selected source and HDMI output are 4K.
- Recordings appear as segments, without a scrub timeline. Time jumps reconnect RTSP and may take several seconds.
- The recorder integration currently interprets recording timestamps as local wall time with a literal `Z`. Firmware returning true UTC needs a protocol configuration adjustment; compatibility is not universal.
- Broader device compatibility, long-duration playback and network recovery need further testing.

## Dependencies

Video playback uses [VideoLAN libVLC](https://code.videolan.org/videolan/libvlcjni) 3.7.6 (LGPL 2.1). Preserve its applicable license notices and relinking obligations when distributing APKs. This project currently builds development APKs, without a Play Store release workflow.

## License

The app’s original source code is available under the [MIT License](LICENSE). Third-party dependencies retain their own licenses.
