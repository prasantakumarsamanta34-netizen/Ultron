# Ultron Assistant – 16 Theme Update

## Included
- Expanded the theme selector from 4 to 16 preset palettes/styles based on the two supplied design boards.
- Theme selector now lays out all presets in a scrollable two-column grid.
- Added a `Custom Theme` card that opens Android's system image picker and applies the selected image as the full-screen background.
- Selected custom background URI is persisted and restored on next launch.
- Selecting a preset theme clears the custom image so that the preset's own background returns.
- Existing character provider and AnimeAvatar emotion/lip/eye animation code are preserved.

## Important asset limitation
The supplied project contains a single layered character artwork set. Its existing eye and mouth layers can animate, but clothing and hands are part of the base artwork rather than independent rig layers. Therefore the 16 presets change the app's overall palette and avatar accent effects; genuinely different shirt designs and independent hand animation require separate character artwork/rig layers for each outfit. This update does not claim to create those missing assets.

## Validation
- Checked changed Kotlin files for balanced braces and parentheses.
- Verified the preset list contains 16 themes.
- A full Android Gradle build could not be run in this environment because Gradle/Android SDK tooling is not installed here. Please run `:app:assembleDebug` in AndroidIDE to perform the device-project build check.

## Theme-aware avatar clothing update
- Added `avatar_clothes_mask.webp`, a garment-only alpha mask for the existing avatar artwork.
- The animated avatar now overlays the selected theme's accent colour on the clothing area whenever the theme changes (including smooth theme transitions).
- Face, eye and mouth layers remain separate so existing blink, expression and lip-sync animation anchors are preserved.
- Note: this changes the clothing colour/tint per theme while keeping the same base outfit silhouette. Distinct clothing cuts/outfits require separate matching character artwork assets.

## Theme-colour character fix (jacket + neon now follow every theme)
Problem: the old overlay only tinted a partly-wrong clothes mask (it included neck skin and missed the cuff/sleeve), the jacket art is
almost black so a tint was barely visible, and the bright blue neon strips / headphone / rim light were never recoloured.

Now (AnimeAvatar.kt, all colours derived from the theme palette, recalculated every frame so the theme transition is smooth):
- `avatar_base_clean.webp` – base art with the blue neon removed.
- `avatar_garment.webp` – jacket shading map (cleaned mask: no skin, includes cuff/sleeve/hood). Jacket colour = `accentSoft` hue.
  Dark-background themes get a lighter jacket (silhouette separates from the background); light themes get a deep "ink" jacket.
- `avatar_neon_a.webp` – neon strips, headphone ring, rim light -> `accent` (with white-hot core).
- `avatar_neon_b.webp` – violet highlights -> `accent3`.
- A per-theme `avatar_outfit_NN` image (if you add one) still wins over this system.
- Regenerate the layers any time with: `python3 tools/gen_theme_layers.py app/src/main/res/drawable-nodpi`
  (needs numpy, scipy, opencv-python, pillow; input = avatar_base.webp + avatar_clothes_mask.webp).
- Not built here (no Android SDK): please run `:app:assembleDebug` in AndroidIDE.
