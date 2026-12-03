package io.github.lenkr0.verba.overlay

import io.github.lenkr0.verba.settings.LookupWhere
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The orders of events were recorded on emulators with Android 13 and 16. */
class FrontWatcherTest {
    private var time = 10_000L
    private val watcher = FrontWatcher { time }

    private fun after(ms: Long) = apply { time += ms }
    private fun app(name: String) = watcher.appWindow(name)
    private fun home() = watcher.launcherWindow(activity = true)
    private fun recentsList() = watcher.launcherWindow(activity = false)
    private fun homeKey() = watcher.homeKey()
    private fun recentsKey() = watcher.recentsKey()
    private fun expect(front: InFront) = assertEquals(front, watcher.inFront)

    @Test
    fun nothingIsClearAtTheStart() = expect(InFront.Unclear)

    @Test
    fun homeKeyOnTheHomeScreen() {
        homeKey()
        expect(InFront.Home)
    }

    @Test
    fun homeKeyReportedAfterTheNextApp() {
        app("mihon")
        after(3_000).home()
        after(300).app("brave")
        after(200).homeKey()
        expect(InFront.App("brave"))
    }

    @Test
    fun homeKeyReportedBeforeTheHomeScreen() {
        app("mihon")
        after(3_000).homeKey()
        after(54).home()
        expect(InFront.Home)
        after(300).recentsList()
        expect(InFront.Home)
    }

    @Test
    fun homeKeyReportedAfterTheHomeScreen() {
        app("mihon")
        after(800).home()
        expect(InFront.Unclear)
        after(470).homeKey()
        expect(InFront.Home)
    }

    @Test
    fun backToTheHomeScreen() {
        app("mihon")
        after(3_000).home()
        expect(InFront.Home)
    }

    @Test
    fun homeScreenReportsItselfAfterTheAppFromRecents() {
        app("mihon")
        after(3_000).recentsList()
        after(6).home()
        after(480).recentsKey()
        expect(InFront.Unclear)
        after(2_500).app("brave")
        after(50).recentsList()
        expect(InFront.App("brave"))
        after(50).home()
        expect(InFront.Unclear)
    }

    @Test
    fun appFromRecentsThatDoesNotReportItself() {
        app("mihon")
        after(3_000).recentsKey()
        after(20).recentsList()
        after(5).home()
        after(460).home()
        after(2_600).recentsList()
        expect(InFront.Unclear)
        assertEquals("mihon", watcher.app)
    }

    @Test
    fun recentsWithoutAListOfItsOwn() {
        app("mihon")
        after(3_000).home()
        expect(InFront.Home)
        after(480).recentsKey()
        expect(InFront.Unclear)
        after(2_000).home()
        expect(InFront.Unclear)
    }

    @Test
    fun fromRecentsToTheHomeScreen() {
        app("mihon")
        after(3_000).recentsList()
        after(6).home()
        after(480).recentsKey()
        after(2_000).home()
        after(40).home()
        after(17).recentsList()
        after(130).homeKey()
        expect(InFront.Home)
    }

    @Test
    fun quickSwitchWithTheKeyReportedLate() {
        app("mihon")
        after(3_000).recentsList()
        after(5).home()
        after(500).home()
        after(100).app("brave")
        after(10).recentsKey()
        expect(InFront.App("brave"))
        // The key is long over when the user goes back to the home screen
        after(5_000).home()
        expect(InFront.Home)
    }

    @Test
    fun fromTheHomeScreenIntoAnApp() {
        app("mihon")
        after(3_000).homeKey()
        after(50).home()
        after(3_000).app("brave")
        expect(InFront.App("brave"))
    }

    @Test
    fun showsWhereTheUserWantsItAndWhenInDoubt() {
        val apps = setOf("mihon")
        assertTrue(LookupWhere.Everywhere.shows(InFront.Home, apps))
        assertFalse(LookupWhere.Apps.shows(InFront.Home, apps))
        assertTrue(LookupWhere.Apps.shows(InFront.App("brave"), apps))
        assertTrue(LookupWhere.Apps.shows(InFront.Unclear, apps))
        assertFalse(LookupWhere.Chosen.shows(InFront.Home, apps))
        assertTrue(LookupWhere.Chosen.shows(InFront.App("mihon"), apps))
        assertFalse(LookupWhere.Chosen.shows(InFront.App("brave"), apps))
        assertTrue(LookupWhere.Chosen.shows(InFront.Unclear, apps))
        assertFalse(LookupWhere.Chosen.shows(InFront.Unclear, emptySet()))
    }
}
