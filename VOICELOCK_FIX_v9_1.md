# v9.1 - Voice lock fix ("awaaz owner se match nahi ho rahi")

## Asli wajah
1. Session me mic alag hota hai (VOICE_COMMUNICATION + echo-cancel + gain) jabki awaaz enrol/wake me VOICE_RECOGNITION se save hui -> same owner ka voice-print door nikalta tha.
2. Voice lock ko awaaz noise-gate ke BAAD milti thi (soft shabd silence ban jate the) aur Ultron ki apni awaaz (speaker) bhi "dusri awaaz" ginti thi.
3. Ek bhi "stranger" verdict 45 s ke liye saare kaam block kar deta tha; aur owner 60 s se zyada "pakka match" na ho to bhi block.
4. Wake ke liye chhoti awaaz ("Hey Ultron") strict judge hoti thi.

## Fix
- VoiceLock ko noise-gate se pehle ki saaf awaaz milti hai; Ultron bol rahi ho to judge nahi hota (echo != stranger).
- Judge ka apna AGC (wake/enrol jaisa level).
- Session-mic voice print auto-seekhta hai (verified wake ke baad pehle vakya) aur phone me save rakhta hai.
- Stranger tabhi jab saaf alag awaaz + kaafi bolna (>=60 frames). Chhoti awaaz kabhi stranger nahi.
- Gray zone chauda (0.22); owner ek baar verify ho to 5 min tak trust, har match par refresh. Stranger block sirf 15 s, owner ki agli awaaz par hat jata hai.
- Session start (wake ya app ka mic button) = owner. Typed/wake command = owner.
- Wake: near-match accept. Tool: judge khatam hone tak ~2.5 s intezaar.
- Enrol: outlier limit 0.50 -> 0.60.
Agar abhi bhi dikkat ho: Settings > Hey Ultron > "Meri awaaz record karo" se dobara record karo (purani learned session voice bhi saaf ho jati hai), ya strictness "Loose" karo.
