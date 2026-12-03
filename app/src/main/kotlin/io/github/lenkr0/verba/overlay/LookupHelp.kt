package io.github.lenkr0.verba.overlay

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.ui.components.VerbaAlertDialog

const val LOOKUP_HELP_TAG = "lookup_help"

/** How to get the button back when it is [stopped], and what helps against the device ending Verba. */
@Composable
fun LookupHelpDialog(stopped: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    VerbaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (stopped) R.string.lookup_stopped_title else R.string.lookup_help_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag(LOOKUP_HELP_TAG),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (stopped) {
                        stringResource(R.string.lookup_stopped_steps, stringResource(R.string.lookup_service_label))
                    } else {
                        stringResource(R.string.lookup_help_body)
                    },
                )
                Text(
                    stringResource(R.string.lookup_help_prevent),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(stringResource(if (isXiaomi()) R.string.lookup_help_xiaomi else R.string.lookup_help_battery))
                if (isXiaomi()) {
                    OutlinedButton(onClick = { openAutostart(context) }) { Text(stringResource(R.string.lookup_help_autostart)) }
                }
                OutlinedButton(onClick = { openAppInfo(context) }) { Text(stringResource(R.string.settings_lookup_app_info)) }
            }
        },
        confirmButton = {
            if (stopped) {
                TextButton(onClick = { onDismiss(); openAccessibilitySettings(context) }) {
                    Text(stringResource(R.string.settings_lookup_open))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

/** Xiaomi, Redmi and Poco. */
private fun isXiaomi() = Build.MANUFACTURER.equals("xiaomi", ignoreCase = true)

/** Xiaomi's own page; nothing in Android says whether it is there. */
private fun openAutostart(context: Context) {
    val page = Intent().setComponent(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    )
    try {
        context.startActivity(page)
    } catch (_: ActivityNotFoundException) {
        openAppInfo(context)
    } catch (_: SecurityException) {
        openAppInfo(context)
    }
}

fun openAccessibilitySettings(context: Context) =
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

fun openAppInfo(context: Context) =
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
