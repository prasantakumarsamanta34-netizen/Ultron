# v6.15
- Wake listener revives within ~3 s after a session (watchdog 1.5 s, restart-queued flag, every early return in fire() re-schedules listening).
- Voice lock: wider thresholds, near-miss accepted, soft/whisper tolerance (+0.08/+0.14 by raw loudness), too-short audio accepted right after owner heard, faster utterance end (250/200 ms), learns more readily.
- Enrolment: any phrase ("hello kaise ho"), free recogniser.
- Soft voice: AGC from rms 45, gain up to 12x.
- Crash log: last crash is shown (copyable) on the splash screen of the next launch.
- v6.17: stranger refusal. A task from a voice that is not the owner is refused; Ultron says (Girlfriend) "aap mere boyfriend nahi ho, isliye main ye kaam nahi kar sakti" / (Normal, Agent) "ye awaaz <naam> ki awaaz se match nahi ho rahi". Session voice check tightened (stranger band smaller).
- v6.18: far-field: 8 enrolment samples incl. far/corner, far owner voices learned, outlier limit relaxed.
- v6.19: instant off (short 'bas/band karo/bye' ends session in ~0.9 s), re-listen after session in 40 ms, faster mic retry.
