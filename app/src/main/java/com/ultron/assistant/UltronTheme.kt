package com.ultron.assistant

import android.graphics.Color

data class UltronTheme(
    val name: String,
    val bgTop: Int,
    val bgBottom: Int,
    val surface: Int,
    val surface2: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val accent2: Int,
    val accentSoft: Int,
    /** Third neon colour (pink family) used by glows, rings and borders. */
    val accent3: Int = Color.rgb(255, 92, 200),
    /** 0f = dark glass, 1f = light glass. Interpolated during theme transitions. */
    val light: Float = 0f,
    val tagline: String = ""
) {
    val isLight: Boolean get() = light >= 0.5f

    /** Colour-by-colour blend used for the smooth theme transition. */
    fun lerp(to: UltronTheme, f: Float): UltronTheme {
        if (f >= 1f) return to
        return UltronTheme(
            to.name,
            mix(bgTop, to.bgTop, f), mix(bgBottom, to.bgBottom, f),
            mix(surface, to.surface, f), mix(surface2, to.surface2, f),
            mix(text, to.text, f), mix(muted, to.muted, f),
            mix(accent, to.accent, f), mix(accent2, to.accent2, f), mix(accentSoft, to.accentSoft, f),
            mix(accent3, to.accent3, f),
            light + (to.light - light) * f,
            to.tagline
        )
    }

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * f).toInt().coerceIn(0, 255)
        return Color.argb(
            ch(Color.alpha(a), Color.alpha(b)), ch(Color.red(a), Color.red(b)),
            ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b))
        )
    }
}

object UltronThemes {
    val Aurora = UltronTheme(
        "Neon Dark (Default Style)",
        // Palette taken from the Ultron character artwork: deep navy, neon cyan / blue / purple / pink.
        Color.rgb(2, 6, 28), Color.rgb(6, 7, 40),
        Color.rgb(10, 18, 54), Color.rgb(20, 30, 84),
        Color.WHITE, Color.rgb(150, 160, 225),
        Color.rgb(34, 229, 255), Color.rgb(155, 92, 255), Color.rgb(61, 123, 255),
        Color.rgb(255, 79, 216), 0f, "Navy • Cyan • Purple • Pink"
    )

    val Pearl = UltronTheme(
        "Light Mode",
        Color.rgb(246, 248, 254), Color.rgb(228, 232, 250),
        Color.rgb(255, 255, 255), Color.rgb(240, 243, 252),
        Color.rgb(24, 26, 44), Color.rgb(100, 106, 134),
        Color.rgb(56, 108, 255), Color.rgb(150, 76, 255), Color.rgb(93, 137, 255),
        Color.rgb(255, 90, 180), 1f, "Clean light glass"
    )

    val Rose = UltronTheme(
        "Rose Pulse",
        Color.rgb(24, 6, 22), Color.rgb(52, 10, 44),
        Color.rgb(50, 22, 46), Color.rgb(70, 30, 60),
        Color.WHITE, Color.rgb(212, 172, 196),
        Color.rgb(255, 118, 196), Color.rgb(190, 96, 255), Color.rgb(255, 82, 144),
        Color.rgb(255, 160, 120), 0f, "Pink • Magenta • Peach"
    )

    val Ocean = UltronTheme(
        "Ocean Aurora",
        Color.rgb(3, 14, 26), Color.rgb(4, 40, 56),
        Color.rgb(16, 40, 54), Color.rgb(22, 56, 72),
        Color.WHITE, Color.rgb(158, 196, 208),
        Color.rgb(62, 238, 216), Color.rgb(60, 152, 255), Color.rgb(34, 181, 185),
        Color.rgb(150, 124, 255), 0f, "Teal • Blue • Indigo"
    )


    // Sixteen complete colour/style presets based on the two supplied reference boards.
    val CyberTech = UltronTheme("Cyber Tech", Color.rgb(0, 8, 20), Color.rgb(0, 30, 52), Color.rgb(4, 22, 40), Color.rgb(6, 38, 62), Color.WHITE, Color.rgb(130, 205, 225), Color.rgb(0, 238, 255), Color.rgb(0, 112, 255), Color.rgb(0, 180, 255), Color.rgb(40, 255, 220), 0f, "Electric cyan • Tech")
    val Sunset = UltronTheme("Sunset Vibes", Color.rgb(70, 22, 50), Color.rgb(132, 49, 42), Color.rgb(86, 38, 58), Color.rgb(118, 54, 68), Color.WHITE, Color.rgb(255, 210, 194), Color.rgb(255, 151, 93), Color.rgb(255, 92, 163), Color.rgb(255, 170, 108), Color.rgb(255, 214, 127), 0f, "Sunset • Coral • Rose")
    val MidnightBlue = UltronTheme("Midnight Blue", Color.rgb(1, 10, 35), Color.rgb(0, 20, 65), Color.rgb(5, 23, 58), Color.rgb(10, 36, 82), Color.WHITE, Color.rgb(151, 184, 235), Color.rgb(32, 125, 255), Color.rgb(74, 80, 255), Color.rgb(35, 100, 255), Color.rgb(0, 218, 255), 0f, "Deep blue • Ice")
    val Glass = UltronTheme("Glassmorphism", Color.rgb(64, 92, 140), Color.rgb(136, 91, 165), Color.rgb(73, 94, 142), Color.rgb(116, 119, 178), Color.WHITE, Color.rgb(230, 232, 255), Color.rgb(99, 220, 255), Color.rgb(181, 124, 255), Color.rgb(125, 183, 255), Color.rgb(255, 140, 225), 0.25f, "Frosted glass • Aurora")
    val Matrix = UltronTheme("Matrix Green", Color.rgb(0, 12, 8), Color.rgb(0, 34, 18), Color.rgb(0, 25, 15), Color.rgb(0, 48, 27), Color.rgb(225, 255, 232), Color.rgb(122, 196, 144), Color.rgb(0, 255, 105), Color.rgb(45, 190, 86), Color.rgb(0, 180, 80), Color.rgb(155, 255, 60), 0f, "Emerald • Digital")
    val PurpleFantasy = UltronTheme("Purple Fantasy", Color.rgb(20, 6, 48), Color.rgb(58, 15, 92), Color.rgb(39, 17, 70), Color.rgb(62, 28, 100), Color.WHITE, Color.rgb(204, 176, 242), Color.rgb(179, 99, 255), Color.rgb(91, 135, 255), Color.rgb(160, 95, 255), Color.rgb(255, 91, 225), 0f, "Violet • Dream")
    val MinimalClean = UltronTheme("Minimal Clean", Color.rgb(246, 249, 255), Color.rgb(229, 238, 252), Color.WHITE, Color.rgb(240, 245, 253), Color.rgb(24, 35, 60), Color.rgb(100, 117, 148), Color.rgb(37, 125, 255), Color.rgb(102, 91, 255), Color.rgb(70, 143, 255), Color.rgb(35, 190, 225), 1f, "Clean • Bright • Simple")
    val DarkLuxury = UltronTheme("Dark Luxury", Color.rgb(8, 8, 10), Color.rgb(26, 21, 14), Color.rgb(24, 22, 20), Color.rgb(40, 34, 25), Color.rgb(255, 246, 220), Color.rgb(184, 170, 140), Color.rgb(245, 196, 85), Color.rgb(189, 137, 45), Color.rgb(210, 165, 68), Color.rgb(255, 224, 145), 0f, "Obsidian • Gold")
    val AnimeGaming = UltronTheme("Anime / Gaming", Color.rgb(10, 5, 32), Color.rgb(20, 13, 66), Color.rgb(24, 15, 55), Color.rgb(37, 23, 83), Color.WHITE, Color.rgb(183, 171, 238), Color.rgb(0, 231, 255), Color.rgb(255, 40, 220), Color.rgb(87, 93, 255), Color.rgb(255, 68, 146), 0f, "Arcade • Neon")
    val NatureSoft = UltronTheme("Nature / Soft", Color.rgb(239, 247, 226), Color.rgb(215, 235, 207), Color.rgb(250, 253, 243), Color.rgb(232, 245, 224), Color.rgb(38, 68, 48), Color.rgb(100, 132, 105), Color.rgb(67, 145, 92), Color.rgb(143, 176, 98), Color.rgb(106, 165, 110), Color.rgb(202, 157, 96), 1f, "Sage • Leaf • Calm")
    val NeonFuture = UltronTheme("Neon Dark Futuristic", Color.rgb(0, 3, 20), Color.rgb(9, 8, 38), Color.rgb(7, 12, 40), Color.rgb(19, 20, 66), Color.WHITE, Color.rgb(151, 169, 229), Color.rgb(0, 238, 255), Color.rgb(255, 34, 214), Color.rgb(52, 94, 255), Color.rgb(255, 55, 139), 0f, "Laser • Neon • Future")
    val Notebook = UltronTheme("Notebook / Sketch", Color.rgb(249, 239, 215), Color.rgb(232, 211, 177), Color.rgb(255, 248, 229), Color.rgb(244, 228, 199), Color.rgb(75, 50, 31), Color.rgb(130, 98, 68), Color.rgb(151, 93, 53), Color.rgb(187, 126, 74), Color.rgb(180, 120, 69), Color.rgb(90, 125, 84), 1f, "Paper • Ink • Warm")
    val AuroraGradient = UltronTheme("Aurora / Gradient", Color.rgb(44, 66, 124), Color.rgb(119, 72, 153), Color.rgb(73, 89, 153), Color.rgb(120, 98, 180), Color.WHITE, Color.rgb(224, 221, 255), Color.rgb(94, 224, 255), Color.rgb(207, 115, 255), Color.rgb(132, 157, 255), Color.rgb(255, 132, 220), 0.18f, "Aurora • Gradient")
    val DarkMinimal = UltronTheme("Dark Minimal", Color.rgb(10, 12, 17), Color.rgb(19, 23, 31), Color.rgb(22, 26, 35), Color.rgb(31, 36, 47), Color.rgb(244, 247, 255), Color.rgb(151, 160, 178), Color.rgb(113, 188, 255), Color.rgb(151, 164, 255), Color.rgb(92, 150, 220), Color.rgb(189, 202, 255), 0f, "Charcoal • Professional")

    // ---- Premium collection (12 extra complete presets) ----
    val RoyalSapphire = UltronTheme("Royal Sapphire", Color.rgb(2, 8, 34), Color.rgb(8, 22, 78), Color.rgb(10, 26, 70), Color.rgb(18, 42, 108), Color.WHITE, Color.rgb(160, 184, 238), Color.rgb(92, 150, 255), Color.rgb(60, 100, 235), Color.rgb(120, 170, 255), Color.rgb(214, 226, 255), 0f, "Sapphire • Silver • Royal")
    val EmeraldElite = UltronTheme("Emerald Elite", Color.rgb(2, 18, 14), Color.rgb(5, 44, 32), Color.rgb(8, 34, 26), Color.rgb(14, 58, 42), Color.rgb(228, 255, 240), Color.rgb(132, 200, 168), Color.rgb(52, 232, 160), Color.rgb(212, 184, 92), Color.rgb(40, 190, 130), Color.rgb(244, 214, 128), 0f, "Emerald • Champagne Gold")
    val RoseGoldNoir = UltronTheme("Rose Gold Noir", Color.rgb(14, 8, 12), Color.rgb(40, 22, 28), Color.rgb(32, 20, 24), Color.rgb(52, 32, 38), Color.rgb(255, 238, 232), Color.rgb(198, 160, 152), Color.rgb(240, 168, 150), Color.rgb(214, 120, 130), Color.rgb(226, 146, 138), Color.rgb(255, 205, 180), 0f, "Noir • Rose Gold")
    val PlatinumFrost = UltronTheme("Platinum Frost", Color.rgb(244, 247, 251), Color.rgb(220, 228, 240), Color.rgb(255, 255, 255), Color.rgb(236, 241, 249), Color.rgb(28, 36, 52), Color.rgb(104, 116, 140), Color.rgb(70, 96, 150), Color.rgb(110, 130, 185), Color.rgb(98, 122, 176), Color.rgb(150, 170, 210), 1f, "Platinum • Ice • Steel")
    val CrimsonVelvet = UltronTheme("Crimson Velvet", Color.rgb(22, 2, 8), Color.rgb(62, 6, 22), Color.rgb(44, 10, 22), Color.rgb(70, 16, 34), Color.rgb(255, 232, 236), Color.rgb(214, 156, 168), Color.rgb(255, 64, 100), Color.rgb(255, 150, 86), Color.rgb(230, 50, 90), Color.rgb(255, 190, 120), 0f, "Velvet red • Ember")
    val CosmicNebula = UltronTheme("Cosmic Nebula", Color.rgb(6, 2, 24), Color.rgb(34, 8, 70), Color.rgb(24, 12, 56), Color.rgb(42, 20, 90), Color.WHITE, Color.rgb(196, 172, 240), Color.rgb(190, 110, 255), Color.rgb(70, 150, 255), Color.rgb(150, 100, 250), Color.rgb(255, 110, 200), 0f, "Nebula • Violet • Pink")
    val HolographicPearl = UltronTheme("Holographic Pearl", Color.rgb(250, 246, 255), Color.rgb(226, 238, 252), Color.rgb(255, 255, 255), Color.rgb(244, 240, 252), Color.rgb(36, 30, 60), Color.rgb(118, 108, 150), Color.rgb(140, 92, 255), Color.rgb(40, 180, 230), Color.rgb(110, 130, 250), Color.rgb(255, 120, 190), 1f, "Pearl • Iridescent")
    val ObsidianTitanium = UltronTheme("Obsidian Titanium", Color.rgb(8, 9, 12), Color.rgb(24, 28, 34), Color.rgb(20, 23, 28), Color.rgb(32, 37, 45), Color.rgb(238, 242, 248), Color.rgb(150, 158, 170), Color.rgb(170, 190, 214), Color.rgb(120, 140, 170), Color.rgb(140, 160, 190), Color.rgb(214, 226, 244), 0f, "Titanium • Graphite")
    val ChampagneIvory = UltronTheme("Champagne Ivory", Color.rgb(252, 246, 234), Color.rgb(238, 224, 198), Color.rgb(255, 252, 244), Color.rgb(246, 237, 216), Color.rgb(62, 46, 24), Color.rgb(132, 110, 76), Color.rgb(176, 128, 40), Color.rgb(206, 160, 70), Color.rgb(190, 142, 52), Color.rgb(224, 188, 110), 1f, "Ivory • Champagne Gold")
    val OceanAbyss = UltronTheme("Ocean Abyss", Color.rgb(0, 6, 18), Color.rgb(0, 26, 52), Color.rgb(4, 20, 42), Color.rgb(8, 34, 66), Color.WHITE, Color.rgb(130, 190, 220), Color.rgb(0, 200, 255), Color.rgb(0, 120, 200), Color.rgb(20, 160, 220), Color.rgb(110, 240, 255), 0f, "Abyss • Deep Cyan")
    val MidnightOrchid = UltronTheme("Midnight Orchid", Color.rgb(16, 4, 28), Color.rgb(46, 10, 62), Color.rgb(34, 14, 48), Color.rgb(54, 22, 74), Color.rgb(255, 236, 255), Color.rgb(206, 164, 220), Color.rgb(232, 110, 255), Color.rgb(160, 90, 255), Color.rgb(200, 96, 240), Color.rgb(255, 150, 210), 0f, "Orchid • Plum")
    val SolarFlare = UltronTheme("Solar Flare", Color.rgb(22, 6, 2), Color.rgb(66, 22, 4), Color.rgb(46, 18, 8), Color.rgb(70, 30, 12), Color.rgb(255, 240, 222), Color.rgb(220, 176, 140), Color.rgb(255, 170, 40), Color.rgb(255, 96, 40), Color.rgb(255, 140, 40), Color.rgb(255, 210, 90), 0f, "Amber • Flame")

    /** First index of the premium collection inside [all]. */
    const val PREMIUM_START = 16

    val all: List<UltronTheme> = listOf(
        Aurora, Pearl, CyberTech, Sunset, MidnightBlue, Glass, Matrix, PurpleFantasy,
        MinimalClean, DarkLuxury, AnimeGaming, NatureSoft, NeonFuture, Notebook, AuroraGradient, DarkMinimal,
        RoyalSapphire, EmeraldElite, RoseGoldNoir, PlatinumFrost, CrimsonVelvet, CosmicNebula,
        HolographicPearl, ObsidianTitanium, ChampagneIvory, OceanAbyss, MidnightOrchid, SolarFlare
    )

    /** Drawable name of this theme's dedicated outfit artwork: avatar_outfit_01 ... avatar_outfit_16 (order of [all]). */
    fun outfitResName(theme: UltronTheme): String? {
        val i = all.indexOfFirst { it.name == theme.name }
        return if (i < 0) null else "avatar_outfit_%02d".format(i + 1)
    }
}
