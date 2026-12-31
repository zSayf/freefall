# Freefall for Android — ChatGPT models

Android-only fork of [colonelpanic8/freefall](https://github.com/colonelpanic8/freefall), under the original MIT license.

This fork replaces the Android session's Skydive connection with a Codex screenshot/action loop using ChatGPT sign-in. Settings selects Astra, Luna, Terra, or an exact Codex model ID available to your account. Subscription usage and model access still apply; no API key is required.

The existing Shizuku/Portal screen capture, input checks, overlay, Stop, interruption and Android text-to-speech remain in use. Voice utterances use Android speech recognition (which may use the device's speech provider); this is turn-based speech, not Skydive's realtime audio/video stream. The app pauses recognition during its spoken reply. Raw microphone audio is not sent to the Codex model.

Each model response must contain one completed, validated screen action. Partial responses, unknown tools and out-of-bounds coordinates do not execute. A failed input stops automatic progress. Screen timestamps and the existing user-correction checks reject stale work. Confirmation requests stop the session for manual review, as in the upstream Android app; they do not grant permission.

The desktop Rust clients, Linux/Windows packaging and website have been removed. Internal `skydive` class names remain where shared input, overlay and regression tests use them.

## Build

Use JDK 17 and the Android SDK. From `android/`:

```powershell
.\gradlew.bat :app:ktlintFormat :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

The development APK is `android/app/build/outputs/apk/debug/app-debug.apk`. It installs alongside the original as **Freefall Codex**, with separate sign-in, Shizuku approval and overlay permissions. Never uninstall the original to resolve a signature mismatch.

## First session

1. Open Freefall Codex and sign in with ChatGPT through the device-code browser flow. Do not share tokens or codes in chat.
2. Authorize this development app in Shizuku (or configure its Portal route), and allow its overlay if desired.
3. Select a model in Settings. Type or dictate a harmless request first. Live microphone uses the phone's Android speech recognizer; availability and language support depend on the phone.
4. Check the actual result and use End to disconnect. Screen content is shared with the selected cloud model during a session.

Account-backed model requests and end-to-end voice/control must be verified on the signed-in phone. A successful build alone is not verification of that access.
