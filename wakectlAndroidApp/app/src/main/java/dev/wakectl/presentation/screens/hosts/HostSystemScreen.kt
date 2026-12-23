package dev.wakectl.presentation.screens.hosts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wakectl.data.remote.Computer
import dev.wakectl.data.remote.HostAgent
import dev.wakectl.presentation.components.ActionButton
import dev.wakectl.presentation.components.BorderedPanel
import dev.wakectl.presentation.components.KeyValue
import dev.wakectl.presentation.components.SectionDivider
import dev.wakectl.presentation.screens.settings.SettingsGlyph
import dev.wakectl.presentation.screens.settings.SettingsIcon
import dev.wakectl.ui.theme.Copper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun HostSystemScreen(
    computer: Computer?, catalogLoading: Boolean, back: () -> Unit, edit: (Computer) -> Unit,
    viewModel: HostSystemViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val address = computer?.agentAddress.orEmpty().trim()
    val addressError = remember(address) { HostAgent.addressError(address) }
    val configured = address.isNotBlank() && addressError == null
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snapshot = state.snapshot.takeIf { computer != null }
    var expanded by rememberSaveable(computer?.id) { mutableStateOf(arrayListOf<String>()) }

    LaunchedEffect(computer?.id, address) {
        computer?.let { viewModel.open(it.id, address) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = Copper.Screen),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back, modifier = Modifier.size(Copper.Touch)) {
                SettingsGlyph(SettingsIcon.BACK, "Back to computer", Copper.Accent)
            }
            Text("wakectl/system", color = Copper.Accent, style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
        }
        SectionDivider()

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Copper.Screen),
            verticalArrangement = Arrangement.spacedBy(Copper.Gap)) {
            item("overview") {
                BorderedPanel("SYSTEM INFORMATION") {
                    if (computer == null) {
                        Text(if (catalogLoading) "Loading computer…" else "Computer no longer exists.", color = Copper.Muted)
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(computer.name, Modifier.weight(1f), color = Copper.Text,
                                style = MaterialTheme.typography.titleLarge)
                            if (configured) EditAgentAddress { edit(computer) }
                        }

                        snapshot?.let {
                            it.details.overview.forEach { field -> KeyValue(field.label, field.value) }
                            KeyValue("Last updated", snapshotDateFormat.format(Instant.ofEpochMilli(it.fetchedAt)))
                            if (configured && it.address != address) {
                                Text("Showing saved information from the previous agent address.",
                                    color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        if (state.loading) {
                            LoadingSystemInformation(if (snapshot == null) "Reading system information…"
                                else "Refreshing system information…")
                        }
                        state.message?.let {
                            Text(it, color = Copper.Warning, style = MaterialTheme.typography.bodySmall)
                        }
                        if (configured) {
                            ActionButton("REFRESH", viewModel::refresh, Modifier.fillMaxWidth(), enabled = !state.loading)
                        } else {
                            Text(addressError ?: "Set the HostAgent address for this computer.", color = Copper.Muted,
                                style = MaterialTheme.typography.bodySmall)
                            ActionButton("SET AGENT ADDRESS", { edit(computer) }, Modifier.fillMaxWidth(), primary = true)
                        }
                    }
                }
            }

            if (snapshot != null) {
                item("copy-all") {
                    ActionButton("COPY ALL", {
                        copySystemText(context, computer?.name ?: "System information", snapshot.details.clipboardText())
                    }, Modifier.fillMaxWidth())
                }
            }

            items(snapshot?.details?.categories.orEmpty(), key = { it.title }) { category ->
                val open = category.title in expanded
                SystemCategoryPanel(category, open) {
                    expanded = ArrayList(if (open) expanded - category.title else expanded + category.title)
                }
            }
        }
    }
}

private val snapshotDateFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    .withZone(ZoneId.systemDefault())

@Composable
private fun EditAgentAddress(edit: () -> Unit) {
    TextButton(onClick = edit, modifier = Modifier.heightIn(min = Copper.Touch)) {
        Text("Edit address", color = Copper.Info, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun LoadingSystemInformation(label: String) {
    Row(Modifier.heightIn(min = Copper.Touch), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
        CircularProgressIndicator(Modifier.size(16.dp), color = Copper.Accent, strokeWidth = Copper.Stroke)
        Text(label, color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemCategoryPanel(category: SystemCategory, expanded: Boolean, toggle: () -> Unit) {
    val context = LocalContext.current
    BorderedPanel(category.title) {
        val expandable = category.groups.isNotEmpty()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
            Row(Modifier.weight(1f).heightIn(min = Copper.Touch)
                .clickable(onClickLabel = if (expanded) "Collapse ${category.title}" else "Expand ${category.title}",
                    enabled = expandable, role = Role.Button, onClick = toggle)
                .then(if (expandable) Modifier.semantics {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                val summary = category.summary ?: when {
                    !expandable -> "No information reported"
                    expanded -> "Hide details"
                    else -> "Show details"
                }
                Text(summary, Modifier.weight(1f), color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
                if (expandable) SettingsGlyph(if (expanded) SettingsIcon.DOWN else SettingsIcon.NEXT, tint = Copper.Accent)
            }
            TextButton(
                enabled = expandable,
                modifier = Modifier.heightIn(min = Copper.Touch)
                    .semantics { contentDescription = "Copy ${category.title}" },
                onClick = { copySystemText(context, category.title, category.clipboardText()) },
            ) {
                Text("COPY", color = if (expandable) Copper.Info else Copper.Muted,
                    style = MaterialTheme.typography.labelLarge)
            }
        }

        if (expanded && category.groups.isNotEmpty()) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                    category.groups.forEach { group ->
                        SectionDivider()
                        group.title?.let {
                            Text(it, color = Copper.Info, style = MaterialTheme.typography.labelLarge)
                        }
                        group.fields.forEach { KeyValue(it.label, it.value) }
                        if (group.flags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Copper.RowGap),
                                verticalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
                                group.flags.forEach { flag ->
                                    Text(flag, Modifier.border(Copper.Stroke, Copper.Border, Copper.Shape)
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                        color = Copper.Text, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    category.note?.let {
                        Text(it, color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun copySystemText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }
}
