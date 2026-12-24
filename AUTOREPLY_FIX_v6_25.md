# v6.25 - AI Auto-Reply fix
- Ab "Koi bhi message kare, sabko auto-reply" option (default ON); groups ke liye alag checkbox (default OFF).
- Reply button WhatsApp ke normal + Wear actions dono me dhoondha jata hai (SEMANTIC_ACTION_REPLY pehle).
- Gemini model order: gemini-2.5-flash pehle (pehle galat model naam par har baar 404 + der).
- AI fail ho to chhota safe reply ("Abhi main busy hoon...") jata hai.
- Save dabane par listener rebind + battery-optimization permission maangta hai.
## Setup
1. Settings > API Key me Gemini key save.
2. Settings > AI Auto-Reply: Enable, WhatsApp tick, "Sabhi contacts" ya contact naam, Save.
3. "Notification access" dabao > Ultron ON (Android 13+: App info > 3 dots > Allow restricted settings).
4. Battery: Unrestricted / Autostart ON (Vivo: iManager > App manager > Autostart).
5. Kisi dusre phone se message bhejo; dialog me "Last local status" dekho.
