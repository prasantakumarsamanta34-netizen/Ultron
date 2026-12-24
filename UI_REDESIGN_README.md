# Ultron – Glassmorphism UI redesign

This describes the original UI redesign. Later updates (Creator Hub, local memory, extra phone actions, 16 themes) did change
`MainActivity`, `UltronLiveClient`, `ActionExecutor`, the Manifest and others; see the other *.md files.

## What's new (all in package com.ultron.assistant)
| File | Role |
|---|---|
| `MainActivity.kt` | Rewritten UI shell: Home, Chat, Themes, Settings, API Key, Creator Hub pages + floating glass nav. Same client calls as before. |
| `UltronTheme.kt` | 16 theme presets (originally 4) + colour lerp for smooth transitions. |
| `UltronDesign.kt` | `GlassDrawable` (glass fill, reflection, neon border), vector `Icons`, `MicButtonView`, `MiniOrbView`. |
| `AuroraBackgroundView.kt` | Animated gradient + drifting neon blobs + particles (~30fps). |
| `VoiceOrbView.kt` | Idle / Listening / Thinking / Speaking: glow, sweep ring, ripples, radial waveform, particles. |
| `CharacterSlot.kt` | Replaceable character (see below). |
| `AvatarView.kt` | Built-in fallback face, now transparent-friendly. |

## Replace the character – no UI code changes
Drop ONE of these into `app/src/main/res/` (first match wins):
1. `raw/ultron_lottie_idle.json` (+ optional `raw/ultron_lottie_speaking.json`) – also add `implementation 'com.airbnb.android:lottie:6.4.0'` to app/build.gradle.
2. `raw/anime1.mp4` (idle/listening) + optional `raw/anime2.mp4` (speaking) – same files as before.
3. `drawable/ultron_character.png|webp` (+ optional `drawable/ultron_character_speaking.png|webp`).
4. Nothing → built-in animated orb face.

`CharacterConfig.clipToCircle` (CharacterSlot.kt): `true` = cropped into the round portal, `false` = un-cropped, larger (best for transparent PNG / Lottie cut-outs).
For a custom source implement `CharacterProvider` and change one line in `MainActivity.onCreate`.

## Notes
* Real backdrop blur is not used (needs API 31+ and is GPU-heavy); the glass look is built from translucent gradients, reflections and the blurred-looking aurora behind them.
* The reference image was not attached to the chat, so the layout follows the written requirements.


## Theme wardrobe design overlays
The avatar now renders theme-specific garment seams, piping, panels and motifs clipped to the clothing mask, aligned with the existing animated character mesh. The base outfit silhouette is shared; entirely different garment silhouettes still require separately illustrated transparent outfit assets.
