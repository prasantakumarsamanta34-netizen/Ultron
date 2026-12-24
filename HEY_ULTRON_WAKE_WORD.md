# "Hey Ultron" wake word (new)

Settings > AI & VOICE > **Hey Ultron** (tap = ON/OFF). First time it asks for Microphone (+ Notifications on Android 13+) and
"Display over other apps".

How it works
- `UltronWakeWordService` (foreground service, microphone type, notification "Ultron ready") listens continuously using
  Android SpeechRecognizer (en-IN, offline preferred, partial results).
- Heard: ultron / hey ultron / ok ultron / meera / अल्ट्रॉन / मिरा -> opens Ultron (works from background and over the lock screen),
  starts the Live voice session, no button needed.
- "Ultron YouTube kholo" -> text after the wake word is sent to Ultron as the first command.
- While Ultron's session is ON the wake service releases the mic (no conflict); when Ultron goes OFF it listens again.
- "mera" (= my) is NOT a wake word, to avoid false triggers.

Limits (honest)
- Not compiled/tested here (no Android SDK). Build in Android Studio and test on a phone.
- SpeechRecognizer is not a true low-power hotword engine: higher battery use than Google's "Hey Google", needs internet on
  most phones, and recognition restarts every few seconds (tiny gaps). Some phones beep on restart (system/notification
  streams are muted while listening).
- After a phone reboot, open Ultron once so the service can start (Android 12+ blocks starting a mic service from boot).
- Battery-saver / OEM "app lock" (Xiaomi, Oppo, Vivo): set Ultron to "No restrictions"/"Autostart ON".
- For a real offline hotword later, replace the engine inside `UltronWakeWordService` (Vosk or Porcupine); nothing else changes.

## v5.5 changes
- **Continuous offline listening (Vosk)**: first time "Hey Ultron" is ON, the app downloads a small offline model (~36 MB, needs
  internet once). After that the mic is opened ONCE and stays open (no on/off restarts, no beeps). Until the model is
  downloaded it uses the old system recogniser. Needs Gradle sync (new deps: vosk-android, jna).
- Android 12+ always shows the green mic dot while ANY app records; only Google's own system hotword can avoid it.
  The dot now stays steady instead of blinking.
- Camera: "camera kholo" / "ye dekho Ultron" opens ULTRON's own camera screen (never the phone camera app). Ultron looks, answers,
  and returns to Ultron Home automatically (also after 30 s if nothing happens).

## v5.6 security: only the owner can wake / control Ultron
1. **Voice lock** (Settings > Voice lock): say "Hey Ultron" 5 times; the average voice print (Vosk speaker model, x-vector) is stored
   on the phone only. Afterwards a different voice saying "Ultron" is ignored. "Voice lock strictness": Off / Strict / Normal / Loose.
   While the lock is ON the system-recogniser fallback is disabled (it cannot check voices), so wake needs the downloaded models.
   Not perfect security (very similar voice / recording can pass; short word = less accurate) -> that's why 2 and 3 exist.
2. **Fingerprint / face / PIN** (AuthGate + AuthActivity) before: phone call, SMS, WhatsApp message/status/media, Instagram/Facebook
   story, delete / uninstall / pay type actions. Valid 5 min after success. Turn off: `AuthGate.REQUIRE_AUTH = false`.
   If the phone has no screen lock at all, nothing to verify against, so it is skipped.
3. **Locked phone = no control**: while the keyguard is locked every tool is refused except timer, alarm, volume, battery,
   flashlight, wake screen. **Voice unlock is now disabled** (`ActionExecutor.ALLOW_VOICE_UNLOCK = false`) because with a
   wake word anyone could otherwise say "Ultron unlock karo". Set it to true to get the old behaviour (then it also needs fingerprint/PIN).
Needs internet once: wake model (~36 MB) + speaker model (~13 MB). Not compiled/tested here.

## v5.7 (owner's request: voice lock only)
- Fingerprint/PIN step, "block when locked" and "voice unlock disabled" are now **OFF** (`AuthGate.REQUIRE_AUTH=false`,
  `ActionExecutor.BLOCK_WHEN_LOCKED=false`, `ALLOW_VOICE_UNLOCK=true`). Ultron works on the lock screen as before.
- Settings > **Wake word**: set your own word/phrase; only that word wakes Ultron (empty = "Ultron"). Word must be a normal
  word the offline model knows.
- **Session voice guard** (`SessionVoiceGuard`): during a session, if the last clear sentence was not the saved owner's voice,
  tools (open app, call, message ...) are refused. Words may still be heard/answered; short sentences are not judged.

## v5.8
Settings > **Hey Ultron** opens ONE page with: Ultron on karna (ON/OFF), Wake word, Voice lock (save voice), Voice lock strictness.

## v5.9 voice-lock reliability fix
- Voice print is now a pool of samples (6 enrolment samples, bad ones dropped, inconsistent enrolment refused). Matching uses
  centroid OR nearest sample. Clearly-matching voices are learned (up to 16 samples), so it improves with use.
- Retry window: owner says "Hey Ultron" 2-3 times; two consistent near-miss attempts within 30 s are accepted. Strangers stay out.
- Fixed: mic thread race after OFF->ON / strictness change (Vosk was marked "broken" and, with the lock on, wake never worked again).
  Strictness/lock changes now call `UltronWakeWordService.reload()` instead of stop+start.
- New: Settings > Hey Ultron > "Voice lock ON/OFF" (keeps the saved voice). "Voice lock strictness" shows the last match distance.
- SessionVoiceGuard: generation-safe thread, sentence is closed on demand right before a tool runs, judges from 0.6 s;
  Strict mode blocks unjudgeable short sentences unless the owner was heard in the last 30 s.
- Thresholds: Strict 0.32, Normal 0.45, Loose 0.58. After updating: re-record your voice once (6 samples).

## v6.0 in-place assist
Wake word now runs Ultron on top of the current screen instead of opening the app (Settings > Hey Ultron > "Usi screen par chalao").
Form tools, voice-matched unlock/fill and limits: see IN_PLACE_ASSIST_NOTES.md.
