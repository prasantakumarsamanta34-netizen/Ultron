# Ultron Assistant Tools / 503 patch report

## Source changes
- `app/src/main/java/com/ultron/assistant/MainActivity.kt`
  - Routed explicit typed requests such as “mera biodata banao”, “resume create karo”, and “application/letter likho” into the existing Tools document workflow before sending them to the general Gemini chat session.
  - Existing unrelated typed chat messages continue to use the prior `sendQuick()` path.
  - The routing selects Tools mode and reuses the existing workflow; it does not create a duplicate tool or call Coding mode.
- `app/src/main/java/com/ultron/assistant/CodingEngine.kt`
  - Preserved the existing bounded transient-error retry behavior and added 0–2 seconds of jitter to the exponential backoff for transient 5xx/429 errors.

## Existing workflow found
- Tools already had step-by-step field collection for Resume, Biodata, Application, and Other Document, with a local document preview/edit/save/PDF flow. This patch connects typed natural-language requests to that existing workflow rather than replacing it.

## Verification
- Source-level inspection and patch applied.
- Gradle build/device tests were not run in this environment. Do not treat this ZIP as a verified APK until `:app:assembleDebug` succeeds in AndroidIDE and the app is tested on-device.
- HTTP 503 can still occur when Gemini servers are overloaded. Retry handling improves recovery but cannot guarantee immediate service availability.
