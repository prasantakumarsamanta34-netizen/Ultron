# Ultron v6 – Safe Enhancement Patch

Existing working automation was preserved. This patch adds only missing lightweight everyday actions:

- Open camera
- Open gallery/photos
- Open contacts
- Open a website directly in Chrome/browser
- Open phone dialer for a number (direct call only when permission exists; otherwise safe dialer fallback)
- Open SMS compose with prefilled number/message (does not send automatically)
- Open Android share sheet with text (does not choose recipient automatically)
- Permanent ULTRON identity label inside the existing animated orb/character portal

Existing Gemini Live, wake/voice, themes, orb engine, Accessibility automation, WhatsApp media/status,
Play Store, Maps, web automation, screen understanding, confirmation gate, volume, flashlight and system
navigation actions were not intentionally removed or replaced.

Notes from the review pass:
- Direct calling (`make_phone_call` with `direct=true`) needs the CALL_PHONE runtime permission. The manifest declares it but the app has no screen that requests it, so unless you grant it manually in system App settings, Ultron falls back to the dialer.
- `open_contacts` / `open_gallery` intents were hardened (see IMPLEMENTATION_STATUS.md). None of these actions were run on a device.
