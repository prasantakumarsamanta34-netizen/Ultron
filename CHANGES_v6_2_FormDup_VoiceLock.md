# v6.2 - form double-name fix + strict Voice lock

## 1. Form fill: name typed twice / name again at the end
- UltronAccessibilityService.setTextRobust: when SET_TEXT succeeded it no longer also pastes (the old compare failed when the app
  reformatted the text -> paste ran too -> "NameName"). Added collapseDouble() safety. typeText() skips text already in the field.
- FormAssist.fillForm: same field never filled twice in one call; field already holding the value is skipped; partial label
  match ("name" inside "Father's name") only used when unambiguous; remembers what it just filled.
- ActionExecutor.typeText: if fill_form just filled that exact text, type_text does nothing (it used to land in the last focused field).
- Prompt: tells Gemini not to call type_text for a value fill_form already filled.

## 2. Voice lock (only my voice)
- Lock ON: fails closed. SESSION_TOLERANCE 0.20 -> 0.10, levels Strict 0.42 / Normal 0.55 / Loose 0.68, "other voice" verdict blocks
  for 45 s, short unjudgeable sentence passes only if the owner matched in last 25 s, guard-not-running -> only owner-verified
  in last 5 min. confirm_action is gated too.
- Lock OFF: any voice can run any task (incl. fill_form / unlock / saved details).
- Settings toggle applies to an already running session at once.
- Not buildable here (no Gradle/Kotlin in this sandbox): please run assembleDebug.

## 3. v6.3 - owner's own voice was rejected in a session ("ye awaaz owner ki nahi")
Cause: enrolment ("Hey Ultron") is recorded with AudioSource.VOICE_RECOGNITION; the session mic is VOICE_COMMUNICATION with echo
cancel / noise suppress and long sentences, so the same person produced a far-away voice print and was refused.
- VoiceLock now learns an in-session voice print ("spool", up to 12 samples) from the sentences right after the voice-verified
  wake word, and later sentences are compared with it (re-enrolling clears it).
- Until 3 session samples are learned: loose comparison with the enrolled print (wider within 90 s of the verified wake word).
- Wake-word strictness levels restored to the original 0.45 / 0.62 / 0.76 (wake check was working; v6.2 had tightened it).
- Known limit: a stranger who speaks within ~90 s after the owner's wake word, before 3 samples are learned, may be learned too.
  Fix: the owner should say 3-4 normal sentences first after enabling / re-recording the lock.

## 4. v6.4 - owner sometimes not recognised (intermittent)
- Three zones per sentence: clear owner / gray / clear stranger. Gray (tired, noisy, far) is accepted ONLY as continuation of the owner
  heard clearly in the last 60 s with no stranger verdict since. A clear stranger is always refused.
- Too-short sentences ("haan", "kholo") follow the same continuity rule (was: 25 s window, unrelated to strangers).
- A tool no longer cuts a still-running sentence early (that gave a bad voice print from half a sentence): it waits up to 1.2 s for
  the natural end; if it must cut, the cut sentence is treated as "unclear", not as a stranger.
- Min speech for a verdict 0.6 s -> 0.45 s; in-session print learns more readily (<= 0.85*threshold) so it covers near/far/tired voices.

## 5. v6.5 - "Hey Ultron" on a locked / screen-off phone + speed
Causes: no CPU wake lock in the wake service (CPU sleeps with screen off -> mic thread stalls), battery optimisation killing the listener,
a stuck "session active" flag silently stopping listening, and the screen staying off after the wake.
- UltronWakeWordService: partial wake lock (timed, renewed), 20 s watchdog (renews the lock, clears a stale session flag, restarts a dead
  listener), URGENT_AUDIO thread priority.
- UltronInPlaceSession: if the screen is OFF when Ultron wakes, switches it ON (20 s) so Ultron shows on the lock screen.
- Manifest: REQUEST_IGNORE_BATTERY_OPTIMIZATIONS; turning Hey Ultron ON now asks to exempt Ultron from battery optimisation.
- Speed: wake-word wait after "Hey Ultron" 1.4 s -> 0.8 s; speaker models preloaded (first task no longer waits for model loading);
  task voice-check waits at most 0.7 s for the sentence to end (was 1.2 s).
- Phone settings still needed on Vivo/Oppo/Xiaomi: Autostart ON + Battery "No restrictions" for Ultron, and lock Ultron in Recents.

## 6. v6.6 - regression fixes ("works only once", voice not recognised well after v6.5)
- Reverted v6.5 changes that could hurt: wake-word wait cap back to 1.5 s (0.8 s cut the sentence mid-way -> too few frames -> ignored;
  Vosk normally finalises by itself ~0.5 s after you stop, so this costs no speed), guard wait back to 1.0 s, removed the -19 audio
  thread priority (could starve other threads).
- Real cause of "second time does not turn on": if the mic was still busy after a session, the listener gave up after 4 tries and stayed
  deaf for 30 s. Now it retries gently up to 12 times (0.9 s ... 3 s), and the failure counter is reset as soon as a session ends.
- Watchdog calmer: acts only after 2-3 identical checks (40-60 s).
- Settings > Hey Ultron > first row now shows the live listener state ("Sun rahi hai", "Mic start nahi ho paya", "Awaaz match nahi hui (0.xx)",
  "awaaz bahut chhoti/unclear") so a failure can be explained instead of guessed.
