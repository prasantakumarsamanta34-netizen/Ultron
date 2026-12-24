# Ultron targeted update — implementation notes

This update keeps the existing project structure and existing theme system. The top-right Home icon now opens Creator Hub; themes remain accessible through Settings > Themes.

Implemented in this source update:
- Local profile display name, defaulting to "User"; Home no longer displays the hard-coded "Boss".
- Profile photo can be selected from the system photo/document picker, copied (downscaled to max 640 px, EXIF rotation applied) into private app storage, shown on Home and Creator Hub, replaced, or removed. A URI saved by the earlier build is migrated once on startup.
- Local fields for YouTube, Instagram, Facebook and Telegram profile/channel links, saved in the existing device SharedPreferences.
- Creator Hub can open each saved link.
- Conversation bubbles are saved locally and restored when the app starts again.
- Recent saved conversation and the current profile name are added to the Gemini Live system context.
- Ultron's identity is specified as Ultron and creator/developer identity as Badal.
- Incoming message prompt asks Ultron to address the current user by their saved profile name.
- The existing theme picker and current API-key settings remain in place.

Fixes in the review pass after this update:
- `MainActivity` compile error: `InputType.TYPE_CAP_WORDS` does not exist; now `TYPE_TEXT_FLAG_CAP_WORDS`.
- Profile photo no longer depends on a persistable URI permission (providers such as Google Photos do not grant one, so the photo vanished after restart) and is decoded memory-safely.
- Saving an empty name stores an empty value (shown/used as "User") instead of writing the literal placeholder into the name field.
- Social links: `@handle` now maps correctly for YouTube, Instagram, Facebook and Telegram; invalid values (spaces) are rejected with a message.
- Chat history is written at most every 700 ms (and on pause) instead of on every streaming transcript chunk.
- `LocalMemory.prompt` strips quotes/control characters from the name before it enters the system prompt.
- Custom theme background image is decoded down-sampled (max ~2560 px) to avoid OutOfMemoryError.
- `open_contacts` uses `ContactsContract.Contacts.CONTENT_URI`; `open_gallery` tries the default gallery app first.

Second review pass (reported problems):
- Home: the profile picture next to the name is removed; the profile now appears only in the top-right corner button (photo if saved, else the profile icon).
- Creator Hub: new "Analyze My Links" button + `analyze_social_links` voice tool (SocialAnalyzer.kt). See README_AUTOMATION.md for what it can and cannot read.
- New `create_folder` tool for the Files app; improved Instagram/Facebook story button pressing. Neither has been run on a device.

Not yet implemented/verified in this source update:
- Real YouTube video upload, channel analytics, OAuth authorization.
- Instagram feed/carousel/Reel publishing. The existing Story flow is left unchanged.
- Facebook Graph API publishing and insights.
- Telegram sending as a personal account or bot.
These require platform-specific authorization/configuration and separate implementation/testing. Saving a profile URL alone does not enable publishing.
- This source was not Gradle-built in this environment (the review pass also had no Android SDK/Gradle/Kotlin compiler and no network), so `:app:assembleDebug` has NOT been run and nothing here is compile- or device-tested; no Gradle wrapper is included in this ZIP, so compile/install validation remains pending. Import into AndroidIDE/Android Studio and build before installing; fix any compile issue if the local Android Gradle Plugin environment differs.

Privacy note: profile fields and recent chat history are saved locally in the app's SharedPreferences. Clearing app data/uninstalling may delete them. Do not store API secrets in profile fields.

## Call fix + small features (latest)
- make_phone_call now accepts contact_name (saved contact lookup) or number; defaults to direct call; requests CALL_PHONE and falls back to dialer instead of silently failing.
- compose_sms accepts contact_name. New tools: set_timer, set_alarm, battery_status, navigate_to. Added SET_ALARM permission.
- Not compiled here (no Android SDK) — build in Android Studio.

## Home corner quick links + favourite song (v6)
- Home top-right: small YouTube / Instagram / favourite-song (note) icons next to the profile button. Tap = dialog to save/edit the link, plus Open.
- Creator Hub has a "Favourite song" field (also saved by Save Profile & Links).
- New voice tools: play_favorite_song, play_music (YouTube / YT Music / Spotify), save_favorite_song, open_social_link.
- Not compiled here (no Android SDK).
