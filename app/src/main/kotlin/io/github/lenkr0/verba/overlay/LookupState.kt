package io.github.lenkr0.verba.overlay

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** What became of the lookup button. */
enum class LookupState {
    Off,
    On,

    /**
     * Turned on, but not running: some devices end apps in the background for good.
     * Android then takes the service for crashed and doesn't start it again until
     * the user turns it off and on (or the app is updated).
     */
    Stopped,
}

/** The service needs a moment after the start of the app. */
private const val START_UP_MS = 3_000L

@Composable
fun rememberLookupState(): LookupState {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val running by LookupService.running.collectAsStateWithLifecycle()
    var stopped by remember { mutableStateOf(false) }
    LaunchedEffect(running, lifecycle) {
        if (running) {
            stopped = false
            return@LaunchedEffect
        }
        // Again after every visit to the settings
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!isTurnedOn(context)) stopped = false else if (!stopped) {
                delay(START_UP_MS)
                stopped = isTurnedOn(context)
            }
        }
    }
    return when {
        running -> LookupState.On
        stopped -> LookupState.Stopped
        else -> LookupState.Off
    }
}

private fun isTurnedOn(context: Context): Boolean = lists(
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
    context.packageName,
    LookupService::class.java.name,
)

/** [services] as Android stores them: "package/class" or "package/.class", separated by colons. */
internal fun lists(services: String?, packageName: String, className: String): Boolean =
    services.orEmpty().split(':').any { service ->
        val (pkg, cls) = service.split('/').takeIf { it.size == 2 } ?: return@any false
        pkg == packageName && (if (cls.startsWith('.')) pkg + cls else cls) == className
    }
