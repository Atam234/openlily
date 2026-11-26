# openlily for Android

A small Android app that turns your phone into openlily's mic and speaker. The
assistant itself (STT → LLM → TTS, tools) still runs on your computer / server; the
phone connects to it over WebRTC using the server's existing `webrtc` mode.

## 1. Start the server so the phone can reach it

```bash
cd server
uv run bot.py --mode webrtc --host 0.0.0.0
```

`--host 0.0.0.0` makes it listen on your LAN (the default is `localhost` only).
Find your computer's LAN IP (e.g. `192.168.1.20`) and make sure port `7860` is
allowed through its firewall.

## 2. Install the app

Build it (needs JDK 17+ and the Android SDK; set `sdk.dir` in `local.properties`
or `ANDROID_HOME`):

```bash
cd android
./gradlew assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

Copy the APK to your phone and open it (allow "install unknown apps"), or
`adb install app/build/outputs/apk/release/app-release.apk`.

> The release build is signed with the debug key so it installs out of the box.
> Configure your own `signingConfig` before publishing to a store.

## 3. Talk

Open **openlily**, tap **Server**, enter `http://<your-computer-ip>:7860`, save,
then tap **Talk** and allow the microphone. Tap **End** to hang up.

## How it works

- `app/src/main/assets/index.html` — the UI and the WebRTC client (the WebView's
  built-in WebRTC). It POSTs an SDP offer to the server's `/api/offer`, sends RTVI
  `client-ready` over the data channel, and shows live transcripts from the RTVI
  `user-transcription` / `bot-output` messages.
- `MainActivity.kt` — native shell: serves the page from a secure origin, grants
  the mic, proxies the signalling HTTP call (so a plain-HTTP LAN server works), and
  switches the phone into voice-call audio mode (echo cancellation, loudspeaker or
  headset) while a session is live.

Min Android version: 8.0 (API 26).
