# Ultron Assistant

Android voice assistant (Kotlin, Gemini Live). No access key; every feature is unlocked.

## Setup
1. Get a free API key at https://aistudio.google.com (no billing needed; rate limits apply).
2. Open this folder in Android Studio (JDK 17, SDK 35). No Gradle wrapper is included.
3. Run `:app:assembleDebug` and install the APK.
4. Paste the key in the app's Settings (API key).
5. Say "Hey Ultron", then re-record your voice under Settings > Hey Ultron.

Models: `gemini-3.8-live` (voice), `gemini-3.8-flash` (coding), set in `ApiConfig.kt`.
Not yet compiled or device-tested. Other .md files are older development notes.
