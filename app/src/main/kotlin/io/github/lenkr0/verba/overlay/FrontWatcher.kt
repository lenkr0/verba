package io.github.lenkr0.verba.overlay

import io.github.lenkr0.verba.settings.LookupWhere

/** What is in front, as far as Android tells. */
internal sealed interface InFront {
    data object Home : InFront
    data class App(val name: String) : InFront

    /** The list of recent apps, an app chosen from it that didn't report itself, or the home screen. */
    data object Unclear : InFront
}

/** Whether the button shows. When in doubt it does: one that has vanished is worse than one too many. */
internal fun LookupWhere.shows(front: InFront, apps: Set<String>): Boolean = when (this) {
    LookupWhere.Everywhere -> true
    LookupWhere.Apps -> front != InFront.Home
    LookupWhere.Chosen -> apps.isNotEmpty() && when (front) {
        InFront.Home -> false
        InFront.Unclear -> true
        is InFront.App -> front.name in apps
    }
}

/**
 * Works out what is in front from window events and the Home and Recents keys.
 * Both come late and out of order: the home screen reports itself after the app
 * opened from Recents, the keys before or after the windows they bring, and
 * Android 13 often doesn't report an app opened from Recents at all.
 */
internal class FrontWatcher(private val now: () -> Long) {
    var inFront: InFront = InFront.Unclear
        private set

    /** The app in front, or the last one that was. */
    var app: String? = null
        private set

    private var appAt: Long? = null
    private var homeKeyAt: Long? = null
    private var recentsKeyAt: Long? = null
    private var launcherLast = false
    private var recents = false

    fun appWindow(name: String) {
        app = name
        appAt = now()
        launcherLast = false
        recents = false
        recentsKeyAt = null
        inFront = InFront.App(name)
    }

    /** [activity]: the home screen itself, not a part of it such as the list of recent apps. */
    fun launcherWindow(activity: Boolean) {
        when {
            activity -> {
                if (isRecent(recentsKeyAt)) recents = true
                inFront = when {
                    isRecent(homeKeyAt) -> InFront.Home
                    recents || isRecent(appAt) -> InFront.Unclear
                    else -> InFront.Home
                }
            }
            // Comes after the home screen, or after the app that has just opened
            isRecent(homeKeyAt) || inFront is InFront.App && isRecent(appAt) -> return
            else -> {
                recents = true
                inFront = InFront.Unclear
            }
        }
        launcherLast = true
    }

    fun homeKey() {
        homeKeyAt = now()
        recentsKeyAt = null
        recents = false
        // On the home screen itself, the key brings no window
        if (launcherLast || inFront == InFront.Unclear) inFront = InFront.Home
    }

    /** The Recents key, or a gesture that may lead there. */
    fun recentsKey() {
        recentsKeyAt = now()
        homeKeyAt = null
        if (launcherLast) {
            recents = true
            inFront = InFront.Unclear
        }
    }

    private fun isRecent(time: Long?) = time != null && now() - time < LATE_MS

    companion object {
        /** How late events come. */
        const val LATE_MS = 1_000L
    }
}
