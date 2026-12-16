<img src="docs/phone-call-translator.svg" alt="Phone Call Translator" width="88" height="88">

# Phone Call Translator

**English** · [Русский](README.ru.md)

Phone Call Translator translates phone conversations between English and Russian. You hear the original English audio and read Russian captions. Speak Russian or type a reply, and the person on the other end hears synthesized English in your voice. They answer a normal phone call and do not need an app.

**Test build for Android 14 and later.** You need a self-hosted bridge and paid provider accounts. Installing the APK alone does not enable calling. The Twilio path uses Twilio rather than injecting audio into a SIM call; the experimental SIM path uses Shizuku to attach to the current carrier call. No root access is required.

> Tell the other person about translation, voice synthesis and cloud processing. Get consent before recording. Do not use the app for emergency calls, voice authentication or sensitive conversations. Live telephone routing and translation latency have not been verified.
>
> **Not for covert recording.** Automatic SIM mode starts translation as soon as Android enters in-call audio mode, without a separate confirmation in the app. Call recording and audio processing may require consent from every participant. Follow your local law and tell everyone on the call; do not use the app where you are not legally allowed to do so.

## Current SIM call (experimental)

The SIM tab attaches to an existing carrier call, not a VoIP call. This path does not use Twilio, dial a number or hang up. The other tabs still use Twilio. Use Shizuku v13 in ADB mode. A successful capability check is not proof of audible audio in either direction.

1. Deploy the **updated** bridge with WSS `/sim` accessible only to your phone. `PUBLIC_HOST` is still required by Compose. Set a private `RELAY_TOKEN` of at least 32 characters. Save the bridge domain, Relay token, Deepgram and OpenAI keys in the app. For speech configure Mimvox or ElevenLabs. SIM never sends Twilio credentials.
2. Open SIM, authorize Shizuku, microphone and notifications. Allow display over other apps for the floating pause button. Granted permissions are checked and disabled. Tap **Run SIM diagnostics**. This check does not access call audio.
3. Choose language directions under **My voice** and **Other caller**. Defaults are Russian → English for your voice and English → Russian for the other caller. **Translate my voice** is enabled by default, so the other person may hear both your original voice and the synthesis. Use captions with typed replies if you prefer to keep your microphone off. Start translation. Audio goes to the bridge and providers. No local SIM history or recording. Use the phone dialer for DTMF.
4. Enable **Start automatically on a call** in the SIM tab to keep a foreground service waiting. The service opens audio only when Android enters in-call audio mode and returns to waiting when the call ends. **Stop translation** turns automatic mode off and closes the service. The service must remain running: Android may kill it or the app process. The notification shows whether it is waiting or translating.
5. During a call, drag the round app button to reposition it; its position is saved. It is teal while translation is active and gray while inactive. Tap to disable or enable translation for that call. The button appears only during a call, not while waiting. Disabling closes the audio session and WebSocket; tapping again retries. Use the notification to reopen Phone Call Translator or stop translation. Stop before switching, holding or merging calls: Android audio mode does not identify individual calls. Exiting in-call audio mode stops translation. Unsupported audio routing can result in silence. Verify the other end on a controlled call, not with a bank.

## How calls work

| Mode | What you hear and see | What the other person hears |
| --- | --- | --- |
| Captions | Original English audio, English text and Russian translation | Typed replies or saved phrases, spoken in English. The microphone stays off. |
| Voice | The same audio and captions | Your Russian speech translated into English after you enable the microphone. |
| IVR | Original audio and a telephone keypad, without speech recognition | DTMF keys and, only if enabled, your microphone without translation. |

The phone connects to `/phone` over WSS. FastAPI creates a Twilio call with inline TwiML. Twilio opens a bidirectional stream to `/media/{random}`. The bridge checks the signature and call SID. It converts 8 kHz G.711 μ-law to 16 kHz mono PCM for playback and Deepgram Nova-3. OpenAI translates finalized text. Typed English bypasses translation. The selected voice provider returns audio for the same stream. DTMF uses `dtmf.digits` without restarting the call.

## 1. Deploy the bridge

Use a Linux server with Docker Engine, Compose v2, Caddy and a domain pointing to the server. Allow HTTPS and certificate validation on TCP 443 and 80. Keep port 8080 on loopback and never expose the voice service on port 8765 to the internet.

Create `.env` in the repository root with permissions `600`. Generate the shared access secret locally with `openssl rand -hex 32`. Replace the example hostname and token. For the first test, restrict `ALLOW_PREFIX` to a complete phone number that you control.

```ini
PUBLIC_HOST=relay.example.org
RELAY_TOKEN=REPLACE_WITH_RANDOM_HEX
ALLOW_PREFIX=+1
LOCAL_URL=http://host.docker.internal:8765
PROFILE=my-voice
MODEL=mimvox
LOCAL_TIMEOUT=45
```

`ALLOW_PREFIX` accepts comma-separated prefixes without spaces. Set geographic and spending limits in Twilio as well. Run from the repository root:

```sh
docker compose config --quiet
docker compose up -d --build relay
docker compose ps
```

Use one worker because the single active call is held in memory. Do not restart during a call. After hanging up, `docker compose down` stops the bridge.

Add this site to the host Caddyfile, using the same domain as `PUBLIC_HOST`:

```caddy
relay.example.org {
    reverse_proxy 127.0.0.1:8080
}
```

Run `caddy validate --config /etc/caddy/Caddyfile` before reloading Caddy. Preserve the original path, WebSocket upgrade and `X-Twilio-Signature` header. Restrict `/phone` to your network if possible, but keep `/media/*` reachable by Twilio. A request to `/` returns 404 by design. Requests to `/phone` without a valid token must fail.

### Local development without Docker

Use Python 3.12 because `audioop` was removed in 3.13. In an activated virtual environment, export the configuration above in your shell. The Python server does not load `.env` automatically.

```sh
cd backend
python -m pip install -r requirements.txt pytest
python -m pytest -q
python -m uvicorn bridge:app --host 127.0.0.1 --port 8080 --no-access-log --ws websockets --ws-max-size 65536
```

Twilio still needs a publicly reachable TLS endpoint for a real call.

## 2. Choose a voice

Use only a voice you have the right to clone. Never commit recordings, API keys, signing keys or `.env` files.

- **Local** sends speech synthesis requests only to `LOCAL_URL`. It does not make transcription or translation local.
- **Cloud** streams `ulaw_8000` from ElevenLabs Flash v2.5. In ElevenLabs, open **Voices → Add a voice → Instant Voice Clone**, upload your own recording, confirm the rights and copy the voice ID and a restricted TTS key into the app.
- **Auto** tries the local service with a 0.75 second HTTP timeout. If it fails before returning audio, the bridge sends that phrase to ElevenLabs. This timeout is not an end-to-end latency guarantee.

### Mimvox

Import a clear English recording of one speaker, set the language to `en` and put the voice ID in `PROFILE`. Enable the built-in API or close the GUI and run `mimvox-server.exe --bind 127.0.0.1:8765 --require-token`. Enter the token on the phone. Check `/health`, `/v1/audio/voices` and `/v1/models` with bearer authentication. Warm up the model before calling. Loading may return 503. `MODEL=omnivoice` selects OmniVoice explicitly.

For a Python bridge on the same host, use `LOCAL_URL=http://127.0.0.1:8765`. For a remote GPU host use a private network and authenticated TLS. `host.docker.internal` refers to the Docker host, not a separate Windows machine. A loopback-only listener is not generally reachable from a Linux container. Mimvox returns each phrase after synthesizing it in full. See [test notes](CHECKS.md) for measured limitations.

### XTTS-v2, F5-TTS and optional PolGen-RVC

Run `backend/sample.py` in a separate GPU environment with compatible PyTorch, CUDA, FastAPI, Uvicorn, NumPy, SciPy, SoundFile and either `coqui-tts` or `f5-tts`. Install licensed weights first. Set `ENGINE=xtts` or `ENGINE=f5`, `SAMPLE=/absolute/path/reference.wav` and optionally `SAMPLE_TOKEN`. F5 also needs the exact transcript in `REFERENCE_TEXT`.

```sh
python -m uvicorn sample:app --app-dir backend --host 127.0.0.1 --port 8765 --no-access-log
```

The first request loads the model. Optional RVC post-processing requires a compatible `Bebra777228/PolGen-RVC` checkout on `PYTHONPATH`, its working directory, trusted weights and a trained `RVC_MODEL`. A WAV alone is not an RVC model.

For Compose, provide your own `GPU_IMAGE`, NVIDIA Container Toolkit, a Compose version supporting `gpus`, `SAMPLE_PATH` on the host, `LOCAL_URL=http://sample:8765` and the engine variables above. Run `docker compose --profile gpu up -d --build`. Keep the network private. The GPU image is not included.

## 3. Configure calling and install Android

1. Create a dedicated Twilio subaccount. Use a voice-capable number or a verified caller ID. Enable only required destinations in Voice Geographic Permissions. Trial accounts may restrict recipients. Toll-free routing depends on origin, carrier and recipient. No incoming number webhook is needed.
2. Obtain the Account SID and Auth Token from that same account, a Deepgram streaming key and an OpenAI key with access to `gpt-4o-mini`.
3. Install JDK 17, Android SDK Platform 35, Build Tools 35.0.0 and Platform Tools. Set `ANDROID_HOME` or `sdk.dir` in `local.properties`. Run `./gradlew test lintDebug assembleDebug` from the root. On Windows use `gradlew.bat`.
4. On the phone, tap **Settings → About phone → Build number** seven times, enable USB debugging in Developer options and authorize the computer. Check `adb devices -l`, then run `adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`. Disable debugging afterwards. This is a debug-signed build, not a production distribution.
5. Open **Phone Call Translator → Settings**. Enter the bridge domain without a scheme, shared token, caller ID in E.164 format, provider keys and voice settings. Separate custom phrases with `|`. Tap **Save**.

**Appearance:** In Settings, select **System**, **Light** or **Dark**. Choose **Default**, **English** or **Русский** for the interface. Both preferences persist independently of call translation. The adaptive launcher icon includes a monochrome layer for Android themed icons.

## 4. Test a call

Start with a number you control. The microphone starts off. Select **Voice** and enable translation, or use **Type to Speak** with RU or EN. Select **IVR** for the keypad. Re-enable the microphone after switching modes. Pair Bluetooth earbuds before choosing **Buds** or **Speaker**. Keep the app in the foreground: leaving it mutes the microphone, and destroying the activity ends the call.

Check caller ID, busy and unanswered calls, both directions of speech, all twelve keypad buttons, headset switching, echo, interruptions, network loss and hangup from either end. Verify the final status in Twilio Call Logs. End any remaining active call in Twilio manually. The server sets a one-hour limit. Measure speech recognition, translation, time to first synthesized audio and audible playback separately, both cold and warm.

## Privacy and storage

Android Keystore protects the AES-GCM key for settings and local history. The trusted bridge receives decrypted provider credentials over TLS for the session. This is **not end-to-end encryption**. The bridge does not persist provider credentials, but needs its own shared access secret. Twilio, Deepgram and OpenAI process data even with local voice synthesis. Check provider retention policies and local engine logs. Avoid logging request bodies, full WebSocket paths or credentials.

History contains finalized translated turns, not IVR audio. Optional summaries use the last 30,000 transcript characters. If enabled with consent, recordings are stored by Twilio and may include IVR audio.

## References

[Twilio WebSocket messages](https://www.twilio.com/docs/voice/media-streams/websocket-messages) · [Twilio translation sample](https://github.com/twilio-samples/live-translation-openai-realtime-api) · [Palabra demo](https://github.com/PalabraAI/twilio-demo) · [Mimvox API](https://github.com/tarpetos/mimvox/blob/main/docs/protocol/09-http-api.md)

## License

Apache License 2.0. See [LICENSE](LICENSE).