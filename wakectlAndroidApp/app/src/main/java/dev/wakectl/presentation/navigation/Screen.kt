package dev.wakectl.presentation.navigation

import dev.wakectl.presentation.components.NavGlyph

enum class Screen(val route: String, val label: String, val icon: NavGlyph) {
    HOSTS("home", "Home", NavGlyph.HOST),
    TERMINAL("terminal", "SSH", NavGlyph.TERMINAL),
    FILES("files", "SFTP", NavGlyph.FILES),
    LOGS("logs", "Logs", NavGlyph.LOGS),
    SETTINGS("settings", "Settings", NavGlyph.SETTINGS),
}
