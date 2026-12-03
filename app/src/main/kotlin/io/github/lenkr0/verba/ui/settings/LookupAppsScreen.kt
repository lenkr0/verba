package io.github.lenkr0.verba.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lenkr0.verba.R
import io.github.lenkr0.verba.settings.AppSettings
import io.github.lenkr0.verba.settings.LookupWhere
import io.github.lenkr0.verba.settings.SettingsRepository
import io.github.lenkr0.verba.ui.components.CheckRow
import io.github.lenkr0.verba.ui.components.RadioRow
import io.github.lenkr0.verba.ui.components.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

const val LOOKUP_APPS_SEARCH_TAG = "lookup_apps_search"

private data class InstalledApp(val packageName: String, val label: String)

/** Where the lookup button shows: everywhere, in all apps or in some. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookupAppsScreen(repository: SettingsRepository, onBack: () -> Unit) {
    val settings by repository.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The chosen ones first; the order stays while choosing
    val apps by produceState<List<InstalledApp>?>(null) {
        val chosen = repository.settings.value.lookupApps
        value = withContext(Dispatchers.IO) { installedApps(context) }.sortedBy { it.packageName !in chosen }
    }
    var query by rememberSaveable { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.lookup_where_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.selectableGroup()) {
                    LookupWhere.entries.forEach { where ->
                        RadioRow(stringResource(where.label), where == settings.lookupWhere) { repository.setLookupWhere(where) }
                    }
                }
            }
            if (settings.lookupWhere != LookupWhere.Everywhere) {
                item { Note(stringResource(R.string.lookup_where_note)) }
            }
            if (settings.lookupWhere == LookupWhere.Chosen) {
                item {
                    SectionHeader(stringResource(R.string.lookup_where_section))
                    if (settings.lookupApps.isEmpty()) Note(stringResource(R.string.lookup_where_none))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.lookup_where_search)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag(LOOKUP_APPS_SEARCH_TAG),
                    )
                }
                items(apps.orEmpty().filter { it.label.contains(query.trim(), ignoreCase = true) }, key = { it.packageName }) { app ->
                    CheckRow(
                        title = app.label,
                        checked = app.packageName in settings.lookupApps,
                        onCheckedChange = { repository.setLookupApp(app.packageName, it) },
                        leading = { AppIcon(app.packageName) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val size = with(LocalDensity.current) { 40.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap(size, size).asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    Box(Modifier.size(40.dp)) { icon?.let { Image(it, contentDescription = null) } }
}

/** What the settings say about it, with the names of the apps. */
@Composable
fun lookupWhereSummary(settings: AppSettings): String {
    val context = LocalContext.current
    val names by produceState<List<String>?>(null, settings.lookupApps) {
        value = withContext(Dispatchers.IO) { installedApps(context).filter { it.packageName in settings.lookupApps }.map { it.label } }
    }
    if (settings.lookupWhere != LookupWhere.Chosen) return stringResource(settings.lookupWhere.label)
    val shown = names ?: return stringResource(LookupWhere.Chosen.label)
    return when (shown.size) {
        0 -> stringResource(R.string.lookup_where_none)
        in 1..3 -> stringResource(R.string.lookup_where_only, shown.joinToString(", "))
        else -> pluralStringResource(R.plurals.lookup_where_count, shown.size, shown.size)
    }
}

@get:StringRes
private val LookupWhere.label: Int
    get() = when (this) {
        LookupWhere.Everywhere -> R.string.lookup_where_everywhere
        LookupWhere.Apps -> R.string.lookup_where_apps
        LookupWhere.Chosen -> R.string.lookup_where_chosen
    }

/** Everything with an icon on the home screen, by name; not Verba, which never shows the button. */
private fun installedApps(context: Context): List<InstalledApp> {
    val packages = context.packageManager
    return packages
        .queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.ResolveInfoFlags.of(0),
        )
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .map { InstalledApp(it.packageName, packages.getApplicationLabel(it).toString()) }
        .sortedWith(compareBy(Collator.getInstance()) { it.label })
}
