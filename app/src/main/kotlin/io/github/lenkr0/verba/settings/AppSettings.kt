package io.github.lenkr0.verba.settings

/** [storageKey] is what gets saved, so enum constants can be renamed safely. */
enum class ThemeMode(val storageKey: String) {
    System("system"),
    Light("light"),
    Dark("dark"),
    ;

    companion object {
        fun fromStorage(value: String?): ThemeMode = entries.firstOrNull { it.storageKey == value } ?: System
    }
}

/** Where the lookup button shows. */
enum class LookupWhere(val storageKey: String) {
    Everywhere("everywhere"),

    /** Not on the home screen. */
    Apps("apps"),

    /** Only in [AppSettings.lookupApps]. */
    Chosen("chosen"),
    ;

    companion object {
        fun fromStorage(value: String?): LookupWhere = entries.firstOrNull { it.storageKey == value } ?: Everywhere
    }
}

/** A place at the screen edge; [height] runs from 0 (top) to 1 (bottom). */
data class ButtonPlace(val right: Boolean = true, val height: Float = 0.6f) {
    fun toStorage() = "${if (right) "right" else "left"},$height"

    companion object {
        fun fromStorage(value: String?): ButtonPlace {
            val (side, height) = value?.split(',')?.takeIf { it.size == 2 } ?: return ButtonPlace()
            return ButtonPlace(side != "left", height.toFloatOrNull()?.coerceIn(0f, 1f) ?: return ButtonPlace())
        }
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val eInkMode: Boolean = false,
    /** The user has answered the "E-ink display detected" question (either way). */
    val eInkPromptAnswered: Boolean = false,
    /** Language words are translated into (BCP 47); defaults to the device language. */
    val targetLanguage: String = "en",
    /** Languages of recent lookups, most recent first. */
    val recentLanguages: List<String> = emptyList(),
    /** Words reviewed for the first time per day. */
    val newPerDay: Int = DEFAULT_NEW_PER_DAY,
    /** Reviews of learned words per day; the rest wait for the next day. */
    val reviewsPerDay: Int = DEFAULT_REVIEWS_PER_DAY,
    /** Where the floating lookup button rests. */
    val lookupButton: ButtonPlace = ButtonPlace(),
    val lookupWhere: LookupWhere = LookupWhere.Everywhere,
    /** Package names. */
    val lookupApps: Set<String> = emptySet(),
) {
    fun shouldSuggestEInk(isEInkDevice: Boolean): Boolean = isEInkDevice && !eInkMode && !eInkPromptAnswered

    companion object {
        const val DEFAULT_NEW_PER_DAY = 20
        const val DEFAULT_REVIEWS_PER_DAY = 200
        const val MAX_PER_DAY = 9999
    }
}
