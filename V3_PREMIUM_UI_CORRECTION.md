# Ultron V3 Premium UI correction

## Changes in this update
- Orb presets now update the full-screen `AuroraBackgroundView` as well as the center orb, and the selected preset is restored on startup unless a custom gallery background is active.
- The Avatar tab keeps the original Ultron character as the default and adds an explicit `Premium Energy Circle` selection. Selecting it hides the character and shows the animated orb; selecting `Original Ultron Avatar` restores the character. The choice persists across restarts.
- Added `PremiumMicOrbView` previews with layered orbital rails, radial energy ticks, a glass core, and a microphone glyph. The real `EnergyCoreView` retains the existing voice-state/audio-level logic and adds a style-dependent radial tick crown.
- Preserved the original app-wide theme cards and custom background picker alongside the five orb presets.
- Orb rendering now includes an organic animated plasma ribbon and a denser lightweight particle field.
- Tab rebuilds clear detached theme-preview references to avoid accumulating stale theme card references.

## Validation
- ZIP archive integrity and source/resource presence should be checked after packaging.
- Android compilation was not run: this package does not include a Gradle wrapper, and the current environment has no Android SDK / `android.jar`. Open the project in AndroidIDE, allow Gradle sync, then run `:app:assembleDebug`.
