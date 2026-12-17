package dev.wakectl.presentation.screens.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import dev.wakectl.presentation.Availability
import dev.wakectl.presentation.components.CopperDropdownMenu
import dev.wakectl.presentation.components.ScreenHeader
import dev.wakectl.presentation.components.SectionDivider
import dev.wakectl.presentation.components.StatusIndicator
import dev.wakectl.ui.theme.Copper
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun SettingsPage(
    path: String,
    action: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(path, actions = action)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Copper.Screen),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            content = content,
        )
    }
}

@Composable
internal fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, Modifier.padding(bottom = Copper.RowGap).semantics { heading() },
            color = Copper.Accent, style = MaterialTheme.typography.labelLarge)
        SectionDivider()

        Column(Modifier.fillMaxWidth().padding(top = Copper.RowGap),
            verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
internal fun SettingsNavigationItem(
    title: String, detail: String, icon: SettingsIcon? = null, open: () -> Unit,
) {
    SettingsRow(title, detail, Modifier.clickable(role = Role.Button, onClick = open), icon) {
        SettingsGlyph(SettingsIcon.NEXT, tint = Copper.Muted)
    }
}

@Composable
internal fun SettingsEntityItem(
    title: String, detail: String, status: String, tint: Color, open: () -> Unit,
) {
    SettingsRow(title, detail, Modifier.clickable(role = Role.Button, onClick = open)) {
        StatusIndicator(status, tint)
        SettingsGlyph(SettingsIcon.NEXT, tint = Copper.Muted)
    }
}

@Composable
internal fun TogglePreference(
    title: String, detail: String, checked: Boolean, change: (Boolean) -> Unit, enabled: Boolean = true,
) {
    SettingsRow(title, detail) {
        Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            for (value in listOf(false, true)) {
                val selected = checked == value
                val label = if (value) "ON" else "OFF"

                Box(
                    Modifier.size(Copper.Touch)
                        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = { change(value) })
                        .semantics { contentDescription = "$title: $label" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(28.dp)
                            .background(if (selected && enabled) Copper.Accent else Copper.Surface)
                            .border(Copper.Stroke, if (selected && enabled) Copper.Accent else Copper.Border),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = when {
                            !enabled -> Copper.Muted
                            selected -> Copper.Background
                            else -> Copper.Text
                        }, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSlider(
    label: String, value: Int, range: IntRange, change: (Int) -> Unit, commit: () -> Unit,
) {
    val fraction = (value - range.first).toFloat() / (range.last - range.first)
    Slider(
        value = value.toFloat(),
        onValueChange = { change(it.roundToInt()) },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        onValueChangeFinished = commit,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = range.last - range.first - 1,
        thumb = {
            Box(Modifier.size(14.dp).background(Copper.Accent).border(Copper.Stroke, Copper.Text))
        },
        track = {
            Box(Modifier.fillMaxWidth().height(4.dp).background(Copper.Border)) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Copper.Accent))
            }
        },
    )
}

@Composable
internal fun ValuePreference(title: String, value: String, detail: String? = null, tint: Color = Copper.Text) {
    SettingsRow(title, detail) {
        Text(value, Modifier.widthIn(max = 180.dp), color = tint, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsRow(
    title: String, detail: String?, modifier: Modifier = Modifier, icon: SettingsIcon? = null,
    end: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().then(modifier).heightIn(min = Copper.Touch).padding(vertical = Copper.RowGap),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Copper.Gap),
    ) {
        if (icon != null) SettingsGlyph(icon, tint = Copper.Accent)

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Copper.Text, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) SettingsNote(detail)
        }

        end()
    }
}

@Composable
internal fun SettingsNote(text: String, color: Color = Copper.Muted) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun PrimarySettingAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    Button(onClick, Modifier.heightIn(min = Copper.Touch), enabled = enabled, shape = Copper.Shape,
        colors = ButtonDefaults.buttonColors(containerColor = Copper.Accent, contentColor = Copper.Background,
            disabledContainerColor = Copper.Surface, disabledContentColor = Copper.Muted),
        contentPadding = PaddingValues(horizontal = Copper.Gap, vertical = Copper.RowGap)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AddSettingAction(label: String, onClick: () -> Unit, enabled: Boolean) {
    var showHint by remember { mutableStateOf(false) }

    val hintOffset = with(LocalDensity.current) { 40.dp.roundToPx() }

    LaunchedEffect(showHint) {
        if (showHint) {
            delay(1800)
            showHint = false
        }
    }

    Box(
        Modifier.size(Copper.Touch).combinedClickable(
            enabled = enabled, role = Role.Button, onClickLabel = label,
            onLongClickLabel = "Show action name", onLongClick = { showHint = true },
            onClick = { showHint = false; onClick() },
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).background(if (enabled) Copper.Accent else Copper.Border, Copper.Shape),
            contentAlignment = Alignment.Center) {
            SettingsGlyph(SettingsIcon.ADD, label, if (enabled) Copper.Background else Copper.Muted)
        }
        if (showHint && enabled) Popup(Alignment.BottomEnd, IntOffset(0, hintOffset), { showHint = false }) {
            Text(label, Modifier.background(Copper.Surface, Copper.Shape)
                .border(Copper.Stroke, Copper.Border, Copper.Shape).padding(Copper.RowGap),
                color = Copper.Text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun SecondarySettingAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick, Modifier.heightIn(min = Copper.Touch), enabled = enabled, shape = Copper.Shape,
        colors = ButtonDefaults.textButtonColors(contentColor = Copper.Info, disabledContentColor = Copper.Muted)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun DestructiveSettingAction(
    label: String, warning: String, onClick: () -> Unit, enabled: Boolean,
) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirm = true }, Modifier.heightIn(min = Copper.Touch), enabled = enabled, shape = Copper.Shape,
        colors = ButtonDefaults.textButtonColors(contentColor = Copper.Error, disabledContentColor = Copper.Muted)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, shape = Copper.Shape, title = { Text("$label?") },
        text = { Text(warning) },
        confirmButton = {
            TextButton({ confirm = false; onClick() }, enabled = enabled,
                modifier = Modifier.heightIn(min = Copper.Touch)) { Text("Delete", color = Copper.Error) }
        },
        dismissButton = { SecondarySettingAction("Cancel", { confirm = false }) },
    )
}

@Composable
internal fun SettingsField(
    label: String,
    value: String,
    change: (String) -> Unit,
    enabled: Boolean,
    error: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = if (error == null) Copper.Text else Copper.Error, style = MaterialTheme.typography.labelLarge)
        TextField(value, change, Modifier.fillMaxWidth().semantics { contentDescription = label },
            enabled = enabled, singleLine = true, shape = Copper.Shape, isError = error != null,
            textStyle = MaterialTheme.typography.bodyLarge, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Copper.Surface, unfocusedContainerColor = Copper.Surface,
                disabledContainerColor = Copper.Surface, errorContainerColor = Copper.Surface,
                focusedIndicatorColor = Copper.Accent, unfocusedIndicatorColor = Copper.Border,
            ))
        if (error != null) SettingsNote(error, Copper.Error)
    }
}

@Composable
internal fun SettingsPicker(
    title: String, selected: String?, options: List<Pair<String, String>>, enabled: Boolean, select: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        SettingsRow(title, null, Modifier.clickable(enabled, role = Role.Button) { expanded = true }) {
            Text(options.firstOrNull { it.first == selected }?.second ?: "Unassigned",
                Modifier.widthIn(max = 160.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (enabled) Copper.Info else Copper.Muted, style = MaterialTheme.typography.bodySmall)
            SettingsGlyph(SettingsIcon.DOWN, tint = Copper.Muted)
        }
        CopperDropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Unassigned") }, onClick = { select(null); expanded = false })
            options.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { select(id); expanded = false })
            }
        }
    }
}

@Composable
internal fun SettingsFormActions(
    enabled: Boolean, saving: Boolean, save: () -> Unit, cancel: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Copper.RowGap, Alignment.End),
        verticalAlignment = Alignment.CenterVertically) {
        SecondarySettingAction("Cancel", cancel, !saving)
        PrimarySettingAction(if (saving) "Saving…" else "Save", save, enabled)
    }
}

internal fun Availability.settingsColor() = when (this) {
    Availability.ONLINE -> Copper.Success
    Availability.OFFLINE -> Copper.Error
    Availability.UNKNOWN -> Copper.Muted
}

internal enum class SettingsIcon { BACK, NEXT, DOWN, ADD, COMPUTER, CONTROLLER, BROKER, TUNE, DISPLAY, SHIELD, INFO, EXTERNAL }

@Composable
internal fun SettingsGlyph(icon: SettingsIcon, description: String? = null, tint: Color = Copper.Text) {
    Canvas(Modifier.size(20.dp).then(if (description == null) Modifier else Modifier.semantics {
        contentDescription = description
    })) {
        val scale = size.width / 24f
        fun line(x: Int, y: Int, endX: Int, endY: Int) =
            drawLine(tint, Offset(x * scale, y * scale), Offset(endX * scale, endY * scale), scale * 1.65f, StrokeCap.Square)
        fun rect(x: Int, y: Int, w: Int, h: Int) {
            line(x, y, x + w, y)
            line(x, y + h, x + w, y + h)
            line(x, y, x, y + h)
            line(x + w, y, x + w, y + h)
        }

        when (icon) {
            SettingsIcon.BACK -> { line(5, 12, 19, 12); line(5, 12, 11, 6); line(5, 12, 11, 18) }
            SettingsIcon.NEXT -> { line(9, 6, 15, 12); line(15, 12, 9, 18) }
            SettingsIcon.DOWN -> { line(6, 9, 12, 15); line(12, 15, 18, 9) }
            SettingsIcon.ADD -> { line(5, 12, 19, 12); line(12, 5, 12, 19) }
            SettingsIcon.COMPUTER -> { rect(3, 5, 18, 12); line(12, 17, 12, 21); line(8, 21, 16, 21) }
            SettingsIcon.CONTROLLER -> {
                rect(6, 6, 12, 12)
                for (p in listOf(9, 15)) { line(3, p, 6, p); line(18, p, 21, p); line(p, 3, p, 6); line(p, 18, p, 21) }
            }
            SettingsIcon.BROKER -> { rect(3, 4, 18, 7); rect(3, 13, 18, 7); line(7, 7, 9, 7); line(7, 16, 9, 16) }
            SettingsIcon.TUNE -> { line(4, 7, 20, 7); line(4, 17, 20, 17); line(9, 4, 9, 10); line(15, 14, 15, 20) }
            SettingsIcon.DISPLAY -> { rect(3, 5, 18, 14); line(7, 10, 10, 12); line(10, 12, 7, 15); line(12, 15, 17, 15) }
            SettingsIcon.SHIELD -> { line(5, 6, 12, 3); line(12, 3, 19, 6); line(5, 6, 5, 14); line(19, 6, 19, 14)
                line(5, 14, 12, 21); line(19, 14, 12, 21) }
            SettingsIcon.INFO -> { rect(4, 4, 16, 16); line(12, 11, 12, 16); line(12, 8, 12, 8) }
            SettingsIcon.EXTERNAL -> { line(9, 6, 18, 6); line(18, 6, 18, 15); line(18, 6, 6, 18) }
        }
    }
}
