# Splash + Intro update (v6_8)
- SplashView.kt: premium "Ultron Assistant" splash, ab 3 second (V2/V3 kahin nahi).
- SplashActivity.kt: 3s ke baad -> pehli baar IntroActivity, baad me seedha MainActivity.
- IntroActivity.kt: Ultron Hindi me bolkar intro deti hai (phone ki Hindi TTS voice), text typing animation, voice-reactive orb,
  story-style progress bar, glass card, Skip, sound on/off button. Bolna khatam hone par agla page khud aata hai.
  Hindi voice installed na ho to silent timed intro chalta hai.
- Sirf ek baar per phone (noBackupFilesDir/ultron_intro_done).
- AndroidManifest.xml: IntroActivity registered.
Dobara dekhne ke liye: App info > Storage > Clear data.
Hindi voice ke liye: Phone Settings > Text-to-speech > Google > Hindi voice data install karo.

# Wake word + Voice lock fix (v6_9)
- AudioAgc.kt (NEW): naya smooth mic gain. Purana code har 100ms chunk ko alag se 4x tak badha deta tha, isse room ka shor bhi
  speech jitna tez ho jaata tha aur awaaz ka voiceprint har baar badal jaata tha (UltronWakeWordService + SessionVoiceGuard dono me).
- VoiceLock.kt: calibration pehle 0.42 tak tight ho sakta tha -> ab kam se kam 0.56. Purane saved prints par bhi lagu.
  Owner pichle 5 min me match hua ho aur chhota miss ho to ek hi baar me accept (Strict me nahi).
- Wake grammar me "hey meera / hi meera / ok meera" variants add.
- IMPORTANT: Settings > Hey Ultron > Voice lock me apni awaaz DOBARA save karo (3 baar), kyunki purana print purani audio processing se bana tha.

# v6_10: splash me girl + "Hey Ultron sirf 2 baar" fix
- Splash: Home wali animated anime girl (AnimeAvatarView) portal se nikalti hai, muskurati hai aur "hi" bolti (mouth + expression) - 3 sec.
  Girl art (avatar_base etc.) na mile to girl nahi dikhti, baaki splash chalta hai.
- UltronInPlaceSession.kt: session ab apne aap band hota hai agar 30s me connect na ho ya 45s se connection toot'ta rahe.
  Pehle "Reconnecting..." status har baar session ko zinda rakhta tha (~5 min) aur us dauran mic Ultron ke paas rehta tha, isliye
  "Hey Ultron" bahar se sunta hi nahi tha. Ab dead session par naya "Hey Ultron" fresh session shuru karta hai.
- UltronWakeWordService.kt: agar Android background se mic service start na hone de to notification aata hai ("Hey Ultron ruk gaya - tap karo").
  Listener dead rahe to 2 restart ke baad native models bhi dobara load hote hain.

# v6_11: wake word - bada reliability fix
- AudioAgc: noise-floor wala gain, halki awaaz (rms ~100) ko 6x tak uthata hai, room ka shor nahi.
- Wake spellings: myra / maira / mayra / miera bhi pehchane jaate hain (grammar + regex).
- Voice lock ON par agar voice-model 2 min me download nahi hua to wake word marta nahi: bina awaaz-check ke chalta hai (status me likha aata hai).
- "Speech service nahi mili" par service ab band nahi hoti, 15s baad dobara try.
- Settings > Hey Ultron status: ab "Suna: <jo suna>", model download %, download fail ka reason sab dikhta hai.
- Naye audio engine ke baad awaaz DOBARA save karo (quiet jagah, 3 baar).

# v6_12: owner voice print + crash fix
- VoiceLock: voice print ab 5 samples ka (normal, tez, bahut dheere, zor se, door se). 4 acche samples zaroori. Self-learning thoda zyada.
- VoskShared.kt (NEW): speech model + speaker model sirf EK baar RAM me (pehle wake service aur session guard dono alag load karte the = double RAM,
  Android process maar deta tha -> "1-2 baar chalke band"). Dono ab shared model use karte hain.
- Wake verdict tez: awaaz ka faisla bolna khatam hote hi (pehle hamesha 1.1s ruka karta tha).
- SessionVoiceGuard: owner ki awaaz "pichhle 3 min me match" chahiye (pehle 10 min), tool check ka intezaar 3s se 1.7s tak kam.
- Non-owner: sirf baat; unlock/form/saved details/tasks nahi (pehle jaisa, ab tighter).
- Voice lock ke models na aayen to 2 min baad wake bina awaaz-check ke chalta hai, par tasks block rehte hain.
