# v5.2
- Mic tab: 9 M-logo mics + Classic only (energy circles removed)
- Avatar tab: Original Ultron (default) + 2 particle spheres (ParticleSphereView) replacing Home character
Build not run (no Android SDK).

# v5.3 - Ultron logo orbs on Home
- Avatar tab: new section "ULTRON LOGO ORBS" with 12 animated orbs (LogoOrbView.kt): Ember, Neon Sky, Violet, Aurora, Crimson, Orbit, Prism, Pulse, Echo, Volt, Silk, Nova. Each has a dark glass core, glowing ring and its own original M mark.
- Choosing an orb puts it in the centre of Home. It runs as a full-screen layer behind the Home page, so its waves, ripples and floating sparks travel all the way to the phone's corners (no cut-off at a view edge). It follows the stage while scrolling and reacts to the real mic / speech level.
- Saved in prefs key `home_avatar_circle`: -1 = Original Ultron, 0..1 = particle spheres, 2..13 = logo orbs.
- Removed: the RGB light that ran around the phone's screen corners (RgbGlowDrawable.kt deleted, foreground + animator removed from MainActivity).
Build not run (no Android SDK): please run :app:assembleDebug in AndroidIDE.
