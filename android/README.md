# openlily for Android

A small Android app that turns your phone into openlily's mic and speaker. The
assistant itself (STT → LLM → TTS, tools) runs on a server — either in the cloud
(e.g. Render) or on your own computer — and the phone connects to it.

| Server URL you enter | Transport the app uses |
| --- | --- |
| `https://…` (cloud, e.g. `https://openlily.onrender.com`) | WebSocket (`/ws-client`) |
| `http://<LAN-IP>:7860` (your computer) | WebRTC (`/api/offer`) |

## 1a. Cloud server on Render

Deploy `server/Dockerfile` as a Render **Web Service** (Docker runtime, Dockerfile
path `./server/Dockerfile`, build context `./server`) and set these environment
variables:

- `OPENAI_API_KEY`, `CARTESIA_API_KEY` — keys for the default brain (or whatever
  your chosen brain needs; see `server/.env.example`).
- `OPENLILY_ACCESS_KEY` — any long random string. Every session must present it,
  so strangers can't spend your API credits. Enter the same value in the app.

Render can't carry WebRTC media (no inbound UDP), which is why cloud sessions use
the WebSocket transport. On the free plan the service sleeps after ~15 minutes
idle; the first connect after that takes up to a minute while it wakes up.

## 1b. Or: server on your own computer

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

Open **openlily**, tap **Server**, enter the server URL (and the access key, if
you set one), save, then tap **Talk** and allow the microphone. Tap **End** to hang up.

Over the WebSocket transport the app is half-duplex, like the local CLI: it sends
silence while the bot is talking so the bot never hears itself through the phone's
speaker. Wait for it to finish (or tap **End**) rather than talking over it.

## How it works

- `app/src/main/assets/index.html` — the UI and both clients. WebSocket: raw PCM16
  audio + JSON messages (format in `server/src/openlily/ws_serializer.py`).
  WebRTC: the WebView's built-in stack POSTs an SDP offer to `/api/offer`. Both send RTVI
  `client-ready` over the data channel, and shows live transcripts from the RTVI
  `user-transcription` / `bot-output` messages.
- `MainActivity.kt` — native shell: serves the page from a secure origin, grants
  the mic, proxies the signalling HTTP call (so a plain-HTTP LAN server works), and
  switches the phone into voice-call audio mode (echo cancellation, loudspeaker or
  headset) while a session is live.

Min Android version: 8.0 (API 26).
