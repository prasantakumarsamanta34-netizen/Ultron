# Ultron – Advanced Phone Automation

Flow: Voice -> Gemini intent -> tool call -> (confirmation card for sensitive steps) -> real screen detection
(AccessibilityService) -> action -> VERIFY -> next action -> result back to Gemini.

Existing code kept: Gemini Live client, voice, orb, ON/OFF + background logic, all old tools (open_app, play_youtube,
settings, volume, flashlight...). Changes to existing files are small: ActionExecutor (new tool routing + gate),
UltronAccessibilityService (+tapAt), AndroidManifest (permissions/queries).

## New files
* `AutomationEngine.kt` – all multi-step flows + Gemini tool declarations + prompt.
* `ConfirmationGate.kt` – real on-screen Confirm/Cancel card (needs "Display over other apps"), spoken fallback.

## New tools
| Tool | What it does |
|---|---|
| describe_screen / tap_element / type_into_element | Generic loop for any app: read numbered elements -> tap/type -> read again |
| toggle_setting | Switch ON/OFF by label on current Settings screen, verifies new state |
| whatsapp_send_media | Latest photo/video (or screenshot/camera/download, n-th) -> WhatsApp share -> contact search -> Send |
| whatsapp_status_text | Updates -> Text status -> type -> Send |
| whatsapp_status_media | Photo/video -> WhatsApp share -> "My status" -> Send |
| instagram_story / facebook_story | Latest (or screenshot/camera/download, n-th) photo/video -> app's official ADD_TO_STORY intent (or its share sheet) -> taps Your story / Share -> verifies the screen closed |
| play_store | search / install / uninstall (official intents + Accessibility, PackageManager verification) |
| maps | search a place or directions (+ optional Start) via official Maps URL |
| browse_web | Open URL/search in Chrome, scroll to and click a button/link by text |
| confirm_action | Spoken-confirmation fallback only |

## Safety
* Confirmation card (user taps Confirm) before: sending WhatsApp messages/photos, posting status, install, uninstall,
  and any tap on a label like Send/Delete/Remove/Reset/Pay/Buy/Checkout/Transfer/Clear data.
  Text messages: set `ConfirmationGate.CONFIRM_TEXT_MESSAGES = false` to skip the card for plain text.
* No passwords/OTP/payment typing; paid apps are refused; system apps and Ultron itself are never uninstalled.
* Nothing bypasses Android: only Accessibility, official intents and normal runtime permissions.

## Permissions to grant once
Accessibility (Ultron Phone Control), Display over other apps (confirmation card), Photos & videos (runtime popup on first use).

## Known limits
* UI automation depends on the target app's labels (English/Hindi labels covered). A WhatsApp/Play Store redesign can break a step;
  the tool then reports exactly which step failed.
* "Which photo": picked by recency/group (latest, screenshot, camera...). It cannot pick by picture content; the card shows a preview.
* Delivery can't be proven by Accessibility: "sent" = Send pressed and WhatsApp closed the share screen / opened the chat.
* Some OEMs block Accessibility clicks on the system uninstall dialog; then the user must press OK.


## Instagram / Facebook story (instagram_story, facebook_story)
Step by step, each step stops with a clear message if it fails:
1. App installed? -> 2. Accessibility ON? -> 3. Photos/Videos permission + a real file found -> 4. On-screen Confirm card
(always shown, because stories are public; set `ConfirmationGate.CONFIRM_SOCIAL_POSTS = false` to skip) ->
5. Open the story composer: official intent `com.instagram.share.ADD_TO_STORY` / `com.facebook.stories.ADD_TO_STORY`,
   otherwise the app's normal share sheet -> 6. Tap "Your story"/"Share" (max 4 taps, English + Hindi labels) ->
7. Verify: the story screen closed / its buttons disappeared. Delivery itself cannot be proven by Accessibility.

Setup (optional but recommended): put a free Facebook App ID in `SocialConfig.FACEBOOK_APP_ID`.
Facebook's official story intent REQUIRES it; without it Facebook falls back to its share sheet.

Text + sticker: pass `text` (any language, drawn in a dark rounded box), `sticker` (emoji, drawn big and slightly tilted)
and `position` (top / center / bottom). Ultron draws them onto the photo itself (1080x1920, whole photo kept, blurred
fill behind) and posts that image, so it does not depend on Instagram/Facebook's own text or sticker menus.
`which="none"` with text/sticker makes a text-only story on a gradient. The composed image is saved in Pictures/Ultron
(deleted again if you press Cancel). Needs Android 10+. Not supported on videos (they post as they are; text/sticker
on a video returns a clear error). Instagram's own interactive stickers (poll, music, link) are not possible this way.

Known limits: needs the apps installed and logged in;
if Instagram/Facebook rename their buttons, the tool reports the screen it ended on and the generic
describe_screen -> tap_element loop can finish the job. Not tested on a device here: please test on your phone
(say "Instagram story pe latest photo laga do") and report what the result message says.

### Story update (permission once, gallery pick, arrow button)
* Confirm card: shown only the FIRST time. After one Confirm it is remembered on the phone
  (`ConfirmationGate.resetSocialAllowed(context)` makes it ask again; `CONFIRM_SOCIAL_POSTS=false` never asks).
* Which photo: Ultron first asks what you want (gallery photo / text-only, which text or emoji). With `which="pick"` (default)
  the system gallery opens and YOU choose; the file is copied to Pictures/Ultron. `latest` is used only if you say "latest".
* Publishing: buttons are pressed with a real touch (not ACTION_CLICK). If no labelled button is visible, Ultron taps the round
  arrow at the bottom right (clickable node first, then fixed screen positions), then "Share". Each label is pressed once.


## Update: Share button, Files folder, social analysis (NOT tested on a device)
* Accessibility helpers: nodes are now also searched in other windows of the same app (dialogs/menus); `press()` taps like a finger first
  (clickable parent's centre) and falls back to ACTION_CLICK; `setTextRobust()` focuses/clicks the field, sets text and falls back to clipboard paste.
* Story posting: label matching also accepts partial labels ("Share to your story", Hindi share labels). Share/Next/Done/Post are pressed a
  2nd time with ACTION_CLICK only if the button is still on screen after the 1st press. "Your story" is still pressed once.
* `create_folder(name, location?)`: opens the Files app (Google Files, Samsung My Files, DocumentsUI, Xiaomi/OPPO/vivo/... if installed),
  finds "New folder" (directly, inside Internal storage, in the menu or via the + button), types the name, presses Create and checks the
  dialog closed and the name is listed. It reports honestly when it could only partly verify. Button labels differ per OEM/version; if a
  label is missing the result contains the current screen so describe_screen/tap_element can continue.
* `analyze_social_links(platform)` and Creator Hub > "Analyze My Links": reads PUBLIC pages of the saved YouTube / Telegram / Facebook / Instagram
  links (no login, no official API). YouTube and public Telegram channels (t.me/s/name) usually give name, subscriber count, recent
  videos/posts. Facebook and Instagram mostly return only the preview title/description (or a login wall). Page text is untrusted data.
