# Skytaps

[![Android checks](https://github.com/himanshujain112/skytaps/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/himanshujain112/skytaps/actions/workflows/android.yml)
[![MIT license](https://img.shields.io/badge/license-MIT-5544DC)](LICENSE)

Control your Android phone by voice or text. **Nimbus**, a small cloud at the edge of the screen, shows what Skytaps heard, highlights the next tap and waits for your approval.

<p align="center">
  <img src="docs/images/home.png" width="30%" alt="Skytaps home with Nimbus, microphone controls and active permissions">
  <img src="docs/images/live.png" width="30%" alt="Nimbus asking before tapping the highlighted Alarm tab in Clock">
  <img src="docs/images/settings.png" width="30%" alt="Choosing local controls, ChatGPT or Gemini in Settings">
</p>

Skytaps is written in Kotlin with Jetpack Compose and Material 3. It runs on Android 9 and newer without root access or a desktop companion. Local commands work without an account.

## Try a live session

1. [Build from source](#build-and-test) or download **skytaps-debug** from a successful [Android workflow run](https://github.com/himanshujain112/skytaps/actions/workflows/android.yml). Unzip the artifact and install the APK. GitHub requires sign-in for artifact downloads.
2. Enable Skytaps in Android Accessibility settings. Grant microphone access to use voice, or select **Type instead**.
3. Choose **Local** and press **Start live listening**. On first use, download the English speech model (about 40 MB) and confirm **Start listening**.
4. Say “Open Clock”, wait for Clock, then say “Tap Alarm”. Check the highlighted tab. Press **Allow** to tap it.
5. Say “cancel” to interrupt the current task. Say “stop listening”, press **Stop**, or use the notification to end microphone capture.

You can drag Nimbus between edges. **Show Nimbus** opens the floating controls without starting live audio. Tap Nimbus on the home screen to dictate a single command and review the transcript before running it.

Local commands also include “Go home”, “Go back”, “Recent apps”, “Scroll down”, “Scroll up”, “Open” followed by a launcher name and “Tap” followed by an exact visible label.

## Choose a provider

| Mode | Live speech recognition | Task planning |
| --- | --- | --- |
| Local | English on the device using [Vosk](https://alphacephei.com/vosk/models) | Built-in commands on the device |
| ChatGPT | English on the device using Vosk | [OpenAI Responses API](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference) through an eligible ChatGPT plan |
| Gemini | Microphone audio streams to [Gemini Transcribe Live](https://aistudio.google.com/docs/live-api/live-transcribe) | [Gemini Flash](https://ai.google.dev/gemini-api/docs/models/gemini-3.8-flash) with a personal API key |

Open **Settings** to change providers. The green **Active** indicator identifies the current choice. Local commands run first. When a command needs a model, only the selected planner receives the request.

- **ChatGPT** uses the [open-source sign-in flow](https://developers.openai.com/siwc/token-sharing-open-source). Continue in your browser, grant plan usage and return to Skytaps. The app uses the first listed model available to your account. Check **Manage usage** for plan limits.
- **Gemini** uses your own [Google AI Studio key](https://aistudio.google.com/apikey). Use a separate key restricted to the Gemini API. Skytaps checks model access before saving it. Live transcription requires its own model access and quota. Google may charge for API use. Never paste keys into issues or commits.

## Privacy and controls

- **Live listening** processes nearby speech continuously after you start it. Speech can trigger actions without a wake word. In Gemini mode even local commands are transcribed by Google. In Local and ChatGPT modes live audio stays on the phone. Single-command dictation uses Android’s recognizer, which may process audio online.
- **Screen access** uses Android accessibility nodes during tasks. Connected planning can share the request, app package, visible labels, control states and recent steps with the selected provider. Labels may include private messages. Avoid sensitive screens. Skytaps sends no screenshots or screen video. It does not upload an inventory of installed apps.
- **Action review** is required for taps, text replacements and model-requested launches. Scrolling, navigation and directly requested app launches can run without approval. A fresh screen check cancels a pending action if the window or controls have changed. Some games and custom views expose little or no usable text.
- **Stopping** cancels pending work. It cannot undo an action that already ran. Locking the phone, returning to Skytaps or losing the accessibility service stops the live session. Each task has a limit of eight steps and three minutes. Stop the session explicitly after a task.
- **Storage** uses Android Keystore to protect credentials and excludes them from backups. There is no persistent task history. The optional speech model is checksum-verified before installation. Skytaps uses an accessibility overlay and needs no separate draw-over-apps permission.

## Build and test

Use JDK 17, Android SDK command-line tools and the included Gradle wrapper. Set `ANDROID_HOME` or configure the SDK in Android Studio.

```sh
sdkmanager 'platforms;android-37.2' 'build-tools;37.0.0' 'platform-tools'
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The installable debug APK is in `app/build/outputs/apk/debug/`. The local release APK in `app/build/outputs/apk/release/` is unsigned. Debug and release builds use the same application ID. Android requires matching signing keys for updates.

## GitHub Actions and releases

[Android CI](.github/workflows/android.yml) runs on pull requests, pushes to main, manual runs and version tags. It tests, lints, builds both APKs and uploads reports and artifacts. Pull requests have read-only repository access and receive no release credentials.

The `release` environment accepts only version tags matching `v*`. Maintainers must add these environment secrets before tagging a release. Forks need their own environment and signing key.

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | Base64-encoded release keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Signing key alias |
| `KEY_PASSWORD` | Private key password |

Keep a secure backup of the signing key. A tag like `v0.1.0` supplies the version name. The workflow run number plus one supplies the version code. After checks pass, a separate job signs and verifies the APK, calculates its SHA-256 checksum and creates a **draft** GitHub release. Publication is manual.

Before considering Play distribution, review [Google Play’s AccessibilityService policy](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en) on autonomous planning and execution.

## Contributing

Read [the contributing guide](CONTRIBUTING.md) before opening a pull request. [Report vulnerabilities privately](SECURITY.md). Keep screenshots and examples free of real personal data.

Skytaps is [MIT licensed](LICENSE). [Third-party components](app/src/main/assets/licenses/Third-party.txt) retain their respective licenses.
