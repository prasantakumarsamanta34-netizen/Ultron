# v6.22 - Voice print hata, Wake name (custom), noise-proof sunna, instant ON/OFF

## 1. Voice print system poora hata diya
- VoiceLock.kt, SessionVoiceGuard.kt delete. Enrol, strictness, voice-lock settings, 13 MB speaker model sab hata.
- Koi bhi "Hey Ultron" bole -> Ultron on. Koi bhi kaam kisi ki bhi awaaz se ho sakta hai.
- Purana saved print aur speaker model phone se apne aap delete ho jate hain (service start par).

## 2. Wake name (Settings > Hey Ultron > Wake name)
- Default: "Hey Ultron" (ya sirf "Ultron"). Niche "Wake name" row se user apna naam rakh sakta hai (jaise Jarvis, Zoya, Friday).
- Khali chhodo / "Default" dabao -> wapas Hey Ultron.
- Custom naam awaaz-ke-hisaab (sound based) se match hota hai (WakeMatcher.kt): "Zoya" = "joya", "Jarvis" = "jar vis" jaise speech-engine ke galat spelling bhi pakad leta hai. Devanagari me likha naam bhi chalta hai.
- Naam ke baad bola gaya vakya pehla command ban jata hai ("Jarvis YouTube kholo").
- Naam kam se kam 3 akshar; bahut chhota/common shabd na rakho (galat on ho sakta hai).

## 3. Achcha sunna, noise par focus nahi
- Wake word (UltronWakeWordService): phone ka NoiseSuppressor + noise gate (VoiceFocus) - shor ke chunks silence ban jate hain, sirf awaaz engine ko jati hai. 50 ms ke chunks = tez reaction.
- "Ultron" ke grammar me decoy words, aur "ultron" shabd ki length/confidence check: kuchh bhi bolne par galat on nahi hota.
- Session (UltronLiveClient): noise gate + "sabse paas / sabse tez awaaz jeetegi" (VoiceFocus focus=true): peeche ki dheemi awaazein, TV, bheed Gemini tak silence ban kar jati hain. Ultron sirf phone ke paas bolne wale user ka jawab deti hai.
- System prompt me AUDIO RULES: sirf main user ko jawab do, background ignore karo, unclear ho to repeat poochho, clear baat ka jawab zaroor do.

## 4. Instant ON/OFF (pichli request)
- Wake recogniser ek baar bana kar cache hota hai (sirf reset()), session band hote hi turant dobara sunna shuru (0 ms), mic retry 40-400 ms.

## Tuning (agar zarurat ho)
- VoiceFocus (AudioAgc.kt): FOCUS_RATIO 0.22 = kitni dheemi awaaz cut ho. Zyada cut chahiye -> 0.30; dheemi awaaz kat rahi ho -> 0.15.
- OPEN_FACTOR 2.0 = noise se kitni upar awaaz ko "bolna" maana jaye.

## Limits
- Ye loudness-based focus hai, voice print nahi: bahut paas ka tez shor / TV phone ke paas ho to wo bhi "main awaaz" ban sakta hai.
- Custom naam free speech se pakda jata hai, isliye default "Hey Ultron" se thoda kam accurate ho sakta hai; saaf, 2-3 syllable ka naam sabse achha.
- Ye code Android par build/test nahi hua (yahan SDK nahi); phone par test zaroor karo.
