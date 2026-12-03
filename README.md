# ABID AI — Multilingual Native Android AI Assistant

**ABID AI** is a native Android AI assistant built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Firebase AI Logic**, **Firebase App Check**, **Room**, and **DataStore**.

## Key Features

- **Animated Splash & Centerpiece AI Orb**: Cosmic dark-navy UI with a custom reactive blue-and-purple plasma orb (`Canvas`) that pulses with microphone volume, thinking state, and speech output.
- **Streaming Gemini AI**: Real-time token streaming via `Firebase.ai` (`gemini-4-hydrogen` default with automatic split-timeout failover to `gemini-3.5-flash-lite`, plus `gemini-3.8-flash` and `gemini-4-argon` support).
- **Multilingual Voice & Text (4 Languages)**:
  - **English**
  - **Urdu** (اردو script)
  - **Roman Urdu** (Latin script)
  - **Punjabi** (Gurmukhi, Shahmukhi, and Roman Punjabi)
- **Native Voice Pipeline**:
  - Android `SpeechRecognizer` with runtime `RECORD_AUDIO` permission handling and live partial transcription.
  - Android `TextToSpeech` with automatic locale/voice selection, speech speed control (`0.6x`–`1.8x`), mute, replay, interrupt-on-mic, and clear notices if an offline voice pack is unavailable.
  - **Hands-Free Mode** while the app is open in the foreground, with explicit Start/Stop controls.
- **Local Persistence & Settings**:
  - Room database for conversation sessions and message history.
  - DataStore Preferences for model selection, language preference, voice toggle, speech speed, and Dark Navy / Daylight themes.

## Architecture

- **MVVM + Repository Pattern**
  - `com.example.ui.AbidAssistantViewModel` — coordinates UI state, streaming jobs, and voice turns.
  - `com.example.data.repository.GeminiAssistantRepository` — Firebase AI Logic streaming, `ThinkingLevel` config, and failover handling.
  - `com.example.data.repository.ChatRepository` & `com.example.data.local.*` — Room persistence.
  - `com.example.data.preferences.SettingsRepository` — DataStore settings.
  - `com.example.voice.VoiceAssistantManager` — `SpeechRecognizer` and `TextToSpeech`.
  - `com.example.ai.AppCheckInitializer` — initializes `FirebaseAppCheck` (`DebugAppCheckProviderFactory` in debug, `RecaptchaAppCheckProviderFactory` in release) before UI rendering.

## Security & Secrets Setup

### 1. Primary Gemini Integration (Firebase AI Logic + App Check)
ABID AI connects to Google Gemini through **Firebase AI Logic** (`Firebase.ai`) authenticated with **Firebase App Check**. No client-side `GEMINI_API_KEY` is embedded in the APK or committed to Git.

1. Ensure `app/google-services.json` is configured for your Firebase project with Firebase AI Logic enabled.
2. For release builds, set `recaptcha_site_key` in `app/src/main/res/values/firebase_applet_config.xml` (or `strings.xml`) with your Android reCAPTCHA Enterprise site key.

### 2. Using the Secrets Gradle Plugin (for Optional Third-Party Secrets)
The **Secrets Gradle Plugin** (`com.google.android.libraries.mapsplatform.secrets-gradle-plugin`) is already configured in this project:
- `gradle/libs.versions.toml` defines `secrets = { id = "com.google.android.libraries.mapsplatform.secrets-gradle-plugin", version.ref = "secretsGradlePlugin" }`.
- `app/build.gradle.kts` enables `buildConfig = true` and points `secrets` to `.env` (gitignored) and `.env.example`.

If you add any third-party API key (or adapt a standalone build outside Firebase AI Logic):
1. Add a placeholder in `.env.example` (e.g., `MY_SERVICE_KEY=PLACEHOLDER`).
2. Configure the real value in the **AI Studio Secrets panel** or in your local `.env` file (never commit `.env`).
3. Read it safely via `BuildConfig.MY_SERVICE_KEY`.

## Build & Run

1. Open the project in Android Studio (JDK 17+, Android SDK 36).
2. Sync Gradle and run on an Android device or emulator (API 24+).
3. Or build from the command line:
   ```bash
   ./gradlew assembleDebug
   ```

## GitHub Actions CI/CD

Push to `main` or `master` (or trigger `Build Debug APK` manually in the **Actions** tab). The workflow `.github/workflows/android-debug-apk.yml` runs `./gradlew testDebugUnitTest` and `./gradlew assembleDebug`, then uploads `app-debug.apk` as a downloadable artifact named **`abid-ai-debug-apk`**.
