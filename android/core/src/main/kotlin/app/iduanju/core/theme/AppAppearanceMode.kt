package app.iduanju.core.theme

/** App-wide appearance preference for the phone and tablet interface. */
enum class AppAppearanceMode(val raw: String, val title: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        const val KEY = "stv.theme.appearance"

        fun fromRaw(raw: String?): AppAppearanceMode =
            entries.firstOrNull { it.raw == raw } ?: SYSTEM
    }
}
