# J.A.R.V.I.S. Android

**Developer:** Ruhullah Hussain

An independently authored Android assistant project. This repository is not a fork of Joyride.

## Implemented in the current prototype

- Native Android app shell and J.A.R.V.I.S. branding.
- Gemini Live API WebSocket transport using the documented `BidiGenerateContent` endpoint and `gemini-3.8-live` model.
- Live setup acknowledgement timeout and immediate server/WebSocket error reporting.
- Realtime 16 kHz mono PCM16 microphone streaming and 24 kHz mono PCM16 playback.
- Android runtime microphone permission, communication audio mode, audio focus, and hardware acoustic echo cancellation when supported.
- First microphone frame, incoming audio frame, playback, and turn-completion diagnostics.
- Function declaration and tool-response path for a limited `computer_action` set: open an installed app, report device and battery information, adjust media volume, and open validated HTTP/HTTPS links.
- User-enabled floating assistant overlay with drag and tap-to-open behavior.

## Not yet implemented or verified

This is still an early prototype, not a finished Skydive/Joyride-equivalent assistant. It does not yet include full accessibility-based screen control, Quick Settings tile, persistent background wake-word service, broad system/app automation, complete Skydive feature parity, release signing, or the final launcher artwork.

A successful GitHub build only verifies compilation and APK packaging. A real device test is still required to confirm that Gemini accepts the API key/model, receives intelligible microphone audio, and returns audible speech. Do not describe the voice round-trip as verified until that test passes.

## Gemini Live transport

The app uses the raw Gemini Live WebSocket API. The API key is entered by the device owner and used for the WebSocket connection. A key embedded in or entered into a mobile client can be extracted; use a restricted key and rotate it if exposed. Ephemeral-token provisioning for supported models is documented by Google, but model compatibility must be checked before enabling it.

## Build

GitHub Actions builds a debug APK on pushes to `main`. Debug APKs are test builds and are not release-signed for distribution.

## Ownership and third-party notices

Original project-authored source is copyright © Ruhullah Hussain. Third-party dependencies and separately licensed assets retain their own licences and notices. This does not transfer ownership of third-party code, trademarks, or assets.
