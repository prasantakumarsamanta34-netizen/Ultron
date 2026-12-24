# Changes in this build

## 1. Full-screen professional Coding editor (Chat > Coding)
- Coding now takes the whole screen (header, Chat/Coding pill and bottom nav are hidden while it is open).
- VS Code style: title bar (back, Ultron voice mic, Run preview, ⋮ menu), file tabs with colour dots, line-number gutter,
  current-line highlight, Dark+ syntax colours, symbol bar while typing (TAB { } ( ) [ ] " ' ; ...), AI prompt dock
  (Generate / Update / Stop), status bar with progress colour + Ln/Col/language.
- Back button / system back returns to Chat.
- Voice: "ek website banao" -> Ultron builds exactly index.html + admin.html (CSS/JS inline) and index.html preview opens
  automatically when finished. Preview has page chips (index.html / admin.html).
  "isse hatao / band karo" -> close_website_preview. "preview dikhao" -> open_website_preview.
  (Games are not given an admin page.)

## 2. Camera
- Camera no longer returns to Home by itself after answering; it stays on.
- New voice tool close_camera: "camera band karo / ye band karo" closes it and returns to Home.
- Saying "camera on karo" again while the screen already exists re-arms it (onNewIntent) - no manual tap needed.

## 3. Creator Hub
- Profile-style hero (gradient banner, ringed avatar, name, "Private · on-device" and links-count chips, Change/Remove photo).
- Sectioned cards: About you, Social presence (brand badges + per-row open button), Favourite song, Analyze, Local memory.
- All saved keys/behaviour unchanged (profile_user_name, social_*, fav_song, Personal Details, Analyze, Clear conversation).

## Files touched
CodingKit.kt, CodingEngine.kt, CameraActivity.kt, ActionExecutor.kt, MainActivity.kt
