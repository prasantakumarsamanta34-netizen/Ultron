# v6.23 - Custom wake name hata, AI Auto-Reply fix

## 1. Custom wake name poora hata
- Settings > Hey Ultron se "Wake name" row aur dialog hata; ab sirf "Hey Ultron" / "Ultron".
- WakeMatcher.kt me fuzzy/custom-name code delete; UltronWakeWordService me sirf grammar recogniser.
- Purana saved custom naam service start par apne aap delete hota hai.

## 2. AI Auto-Reply fixes
- WhatsApp title "Rahul (3 messages)" ko noise maan kar auto-reply skip ho jata tha -> ab sirf chhota system notice skip hota hai.
- Message me "sent" shabd aate hi ("maine file sent kar di") reply ignore hota tha -> ab sirf "You sent" / missed call jaise notice ignore.
- Cooldown/sender key ab "Rahul (3 messages)" aur "Rahul" ko ek hi sender maanta hai.
- Apna bheja reply notification me wapas aaye to dobara reply nahi hota.
- Working Gemini model yaad rakhta hai (pehle har baar 404 wale model se shuru hota tha); timeout 15s.
- Fail hone par asli wajah (HTTP code / message) AI Auto-Reply dialog me "Last local status" ke neeche dikhti hai.
- Contact name matching case-insensitive hai (dialog ka text theek kiya).

Note: Android SDK yahan nahi hai, build/test phone par karo.

## 3. "Hey Ultron" wake dobara theek (v6.23b)
v6.22 ke "noise-proof" filters wake word ko rok rahe the:
- Noise gate hataya: halki / door ki awaaz aur shabd ka shuru kat jata tha. Ab sirf level boost (AGC).
- Grammar me 150+ decoy shabd the, small model "ultron" ki jagah unhe chun leta tha. Ab sirf 15 asli sound-alike.
- Word check dheela: duration 0.04-2.5 s, confidence <= 0.2 par hi reject (pehle 0.10-1.6 s aur <= 0.5).
- Agar phir bhi na ho: Settings > Hey Ultron me "Abhi: Suna: ..." dikhta hai - wahan dekho Ultron kya sun rahi hai.

## 4. Unlock verify + lock screen (v6.23c)
- "Ultron unlock karo": pattern lagane ke baad ab Android (KeyguardManager) se asli lock-state check hota hai (3 s tak). Bina check ke "unlock ho gaya" nahi bola jata.
- 2 koshish (swipe + pattern, dono baar). Unlock ho gaya -> Ultron bolti hai "Haan, phone unlock ho gaya." Nahi hua -> "Unlock nahi ho paya, aap manually unlock kar lijiye."
- Agar model tool call na kare tab bhi ye result Ultron ko bol kar sunane ke liye bheja jata hai (duplicate se bachne ke liye tool answer ho to skip).
- Screen wake ka wakelock unlock ke dauran 15 s (pehle 2.5 s) taaki screen beech me band na ho.
- Wake grammar me "hello ultron / hello meera" add; "Hey/Hello/Ok/Hi Ultron" lock screen par bhi chalta hai (in-place session, mic service + CPU wakelock).
- Zaruri: Settings > Screen Lock Automation me pattern save ho + Phone Control (Accessibility) ON ho. Kuch phones (Vivo/OPPO/Xiaomi) lock screen par gesture reject karte hain - tab Ultron ab sach bolegi ki unlock nahi hua.

## 5. Reinstall / icon ke baad "Hey Ultron" on nahi hota (v6.23d)
Reinstall (ya alag signing se install) par phone se ye sab mit jata hai: wake ON setting, mic / overlay permission, aur ~36 MB offline wake model.
- Settings > Hey Ultron ab seedha batata hai kya kam hai (OFF / mic permission / service band / model download baaki / Display over other apps).
- ON dikh raha ho par service mari hui ho to tap karne par OFF nahi hota, service dobara start hoti hai.

## 6. Model status + Voice lock wapas (v6.24)
### Offline wake model
- Settings > Hey Ultron > "Offline wake model": ON = install ho gaya, nahi to live % progress ("Download ho raha hai... 42%") ya error + tap = dobara download.
### Voice lock (meri awaaz) - naya, simple
- Row "Meri awaaz record karo": 6 baar "Hey Ultron, aaj mausam kaisa hai" bolna hai. Pehli baar ~13 MB voice model download hota hai. Awaaz sirf phone me save hoti hai.
- Row "Voice lock": ON/OFF (awaaz save rahti hai). Row "strictness": Strict 0.40 / Normal 0.55 / Loose 0.70 (cosine distance); neeche last distance dikhta hai - galat reject ho raha ho to Loose karo.
- Wake: "Hey Ultron" tabhi on hota hai jab awaaz match kare (poora vakya sunne ke baad, isliye lock ON me thoda der se on hota hai).
- Session: mic ka har vakya background me judge hota hai; koi bhi kaam (app kholna, call, message, form, unlock...) tabhi chalta hai jab latest awaaz owner ki ho. Dusri awaaz = "Awaaz match nahi hui" aur kaam nahi hota. Halki / chhoti awaaz sirf tab maani jati hai jab owner pichle 60 s me saaf suna gaya ho aur beech me dusri awaaz na aayi ho.
- Type kiya hua text (app me) owner maana jata hai. Harmless tools (battery, volume, torch, timer, alarm) awaaz nahi maangte.
- Limit: ye tez awaaz ki recording / bahut milti-julti awaaz se bachne ki guarantee nahi. Build/test phone par karo; thresholds apni awaaz par adjust karna pad sakta hai.
