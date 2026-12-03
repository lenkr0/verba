package io.github.lenkr0.verba.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupStateTest {
    private val app = "io.github.lenkr0.verba"
    private val service = "io.github.lenkr0.verba.overlay.LookupService"

    @Test
    fun findsTheServiceAmongOthers() {
        assertTrue(lists("$app/$service", app, service))
        assertTrue(lists("$app/.overlay.LookupService", app, service))
        assertTrue(lists("com.example/com.example.Reader:$app/$service", app, service))
    }

    @Test
    fun otherServicesDoNotCount() {
        assertFalse(lists(null, app, service))
        assertFalse(lists("", app, service))
        assertFalse(lists("com.example/com.example.Reader", app, service))
        assertFalse(lists("$app/.overlay.Other", app, service))
        // The test version next to the release
        assertFalse(lists("$app.preview/$service", app, service))
        assertFalse(lists("broken", app, service))
    }
}
