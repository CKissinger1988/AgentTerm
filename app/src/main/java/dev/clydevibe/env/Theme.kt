package dev.clydevibe.env

/** Color scheme for the ClydeVibe terminal appearance. */
internal object Theme {
    /** Light color scheme (default). */
    object Light {
        val primaryBg = 0xFFF8F8F8
        val primaryFg = 0xFF000000
        val secondaryBg = 0xFFFFFFFF
        val cursorBg = 0xFF000000
        val cursorFg = 0xFFFFFFFF
        val selectionBg = 0xFFE0E0E0
        val selectionFg = 0xFF000000
    }

    /** Dark color scheme (default for ClydeVibe). */
    object Dark {
        val primaryBg = 0xFF10151D
        val primaryFg = 0xFFE7EEF6
        val secondaryBg = 0xFF1A1F26
        val cursorBg = 0xFF10151D
        val cursorFg = 0xFFE7EEF6
        val selectionBg = 0xFF1A1F26
        val selectionFg = 0xFFE7EEF6
    }

    /** Solarized Dark color scheme. */
    object Solarized {
        val primaryBg = 0x002B36
        val primaryFg = 0x657B83
        val secondaryBg = 0x073642
        val cursorBg = 0x002B36
        val cursorFg = 0x657B83
        val selectionBg = 0x005F87
        val selectionFg = 0xFDF6E3
    }

    /** Gruvbox Dark color scheme. */
    object Gruvbox {
        val primaryBg = 0x1D2021
        val primaryFg = 0xEBDBB4
        val secondaryBg = 0x3C3836
        val cursorBg = 0x1D2021
        val cursorFg = 0xEBDBB4
        val selectionBg = 0x3C3836
        val selectionFg = 0xEBDBB4
    }
}

/** Available color schemes for the UI. */
internal enum class ColorScheme {
    Light, Dark, Solarized, Gruvbox
}

/** Current color scheme preference. */
internal var currentScheme: ColorScheme = ColorScheme.Dark

/** Applies the given color scheme to the UI components. */
internal fun applyScheme(scheme: ColorScheme) {
    currentScheme = scheme
    // Update UI theme colors - this would be called from the UI layer
    // The actual UI color updates are handled by the Android UI framework
    // based on the values in Theme.{Light,Dark,Solarized,Gruvbox}
}
