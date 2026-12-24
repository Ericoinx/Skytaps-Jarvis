# Skytaps-Jarvis

A hands-free voice assistant that controls your Android phone. Hold the power key, talk, and it sees the screen and acts.

## What it does

- **Voice only.** Every command, approval and confirmation is spoken and answered by voice. Simple device actions don't ask.
- **Power-key assistant.** Long-press the power or side key (set as the default digital assistant) and a small floating overlay starts listening over the current app. It never opens the main screen. No always-on wake word.
- **Sees the screen.** Live screen frames (up to 30 fps locally, keyframes to the model), screen images on by default, Computer Use when labels fail.
- **Multi-step tasks.** An observe, plan, act, verify loop, up to 40 steps and 10 minutes per task.
- **Any language.** Replies in the language you speak.
- **Memory.** Short- and long-term memory, stored only on the device.
- **Any provider.** Gemini, OpenAI or any OpenAI-compatible endpoint (base URL, key, model), chosen in Settings. Nothing is locked to a provider or model. Android speech recognition and text-to-speech are used for providers without native audio.

## Requirements

Android 11 or newer.

## Setup

1. Install the APK and grant accessibility and overlay permissions.
2. Add a provider in Settings (base URL, key, model).
3. Set Skytaps as the default digital assistant so the power key starts it.

## Build

```bash
./gradlew assembleDebug
```

Optional: a private build can bake in provider settings from a local, gitignored `keys.properties` (see `app/build.gradle.kts`). No keys are in this repository.

## Credits and license

Based on [Skytaps](https://github.com/himanshujain112/skytaps) by himanshujain112, AGPL-3.0-or-later; this project stays AGPL-3.0-or-later (see `NOTICE.md`).
