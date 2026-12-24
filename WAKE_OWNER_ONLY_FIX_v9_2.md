# v9.2 - Wake word sirf owner ke "Hey Ultron" par (apne aap / dusre ki awaaz se on hona band)

## Asli wajah (kyun on ho jata tha)
1. Voice match ki limit bahut dheeli thi: Normal 0.55 + "gray" 0.22 = ~0.77 -> lagbhag har awaaz pass ho jati thi. Upar se "owner pichle 5 min me suna gaya" ho to chhoti/ajeeb awaaz bhi pass.
2. Voice lock ON hone par bhi agar voice model (~13 MB) ready na ho to wake bina kisi voice check ke chalta tha. System recogniser fallback me bhi koi voice check nahi tha.
3. Sirf "ultron" (akela) ya adhoora (partial) text sunne par bhi Ultron on ho jati thi (shor / TV / normal baat).
4. Wake ki awaaz-check me "session me seekhi hui awaaz" bhi mix thi; wake ke turant baad koi aur bola to wo bhi owner ki tarah save ho sakta tha.

## Fix
- WakeMatcher: sirf "Hey / Hi / Hello / Ok Ultron" (sentence ke shuru me). Akela "Ultron" ya baat ke beech ka "ultron" ab on nahi karta.
  (`WakeMatcher.REQUIRE_HEY = false` karoge to akela "Ultron" bhi chalega.)
- Wake sirf poora vakya (final result) sunne ke baad - adhoore partial text par kabhi nahi.
- VoiceLock.allowWake naya: distance <= limit -> on. Limit se bas thoda upar (+0.10) -> sirf tab jab owner 30 s me dobara "Hey Ultron" bole aur dono baar ek jaisi awaaz ho. Isse upar / chhoti awaaz / judge na ho paye -> on nahi.
- Wake check me sirf saved awaaz + wake par seekhi huyi awaaz use hoti hai (session wali nahi).
- Owner ki saaf pehchaan me aane wali nayi tarah ki "Hey Ultron" (dheere, door se, jaldi) wake par apne aap seekhi jati hai (max 10, saved awaaz se check karke, bhatakti nahi). Dobara record karne par ye saaf ho jati hain.
- Voice lock ON + voice model ready nahi / system recogniser: wake BAND (koi bhi nahi jagata). Model aate hi apne aap reload.
- Awaaz record karte waqt 6 samples alag andaaz me: normal, normal, dheere, jaldi, door se, tez - taaki owner "kaise bhi bole" pehchana jaye.
- Settings > Hey Ultron: agar awaaz save nahi hai to saaf likha aata hai ki abhi koi bhi on kar sakta hai.

## Zaruri (ek baar)
1. Settings > Hey Ultron > "Meri awaaz record karo" - dobara 6 samples (naye andaaz ke saath).
2. Voice lock ON ho aur strictness "Normal" ho. Neeche "Awaaz distance x.xx (limit y.yy)" dikhta hai:
   - Owner baar-baar reject ho raha ho (distance limit se thoda upar) -> "Loose" karo.
   - Dusre ki awaaz par on ho raha ho -> "Strict" karo.

## Limits
- Android par build/test yahan nahi hua (SDK nahi) - phone par test karo.
- Voice lock recording / bahut milti-julti awaaz se bachne ki guarantee nahi deta.
- Awaaz record nahi hai (ya lock OFF) to koi owner pehchana hi nahi ja sakta - tab "Hey Ultron" kisi ki bhi awaaz se chalega.

## Badli huyi files
WakeMatcher.kt, VoiceLock.kt, UltronWakeWordService.kt (baaki sab same).
