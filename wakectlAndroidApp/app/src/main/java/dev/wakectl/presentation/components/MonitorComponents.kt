package dev.wakectl.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.wakectl.data.local.LogEntry
import dev.wakectl.data.local.Severity
import dev.wakectl.ui.theme.Copper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ScreenHeader(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val titleStyle = MaterialTheme.typography.titleLarge

    Row(
        Modifier.fillMaxWidth().background(Copper.Background)
            .heightIn(min = 60.dp).padding(horizontal = Copper.Screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).padding(vertical = Copper.Screen).semantics { heading() },
            color = Copper.Accent, style = titleStyle, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = titleStyle.fontSize, stepSize = 0.5.sp))
        actions()
    }

    SectionDivider()
}

@Composable
fun BorderedPanel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val top = with(androidx.compose.ui.platform.LocalDensity.current) { 8.sp.toDp() }

    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(top = top).background(Copper.Surface, Copper.Shape)
                .border(Copper.Stroke, Copper.Border, Copper.Shape)
                .padding(start = Copper.Gap, end = Copper.Gap, top = Copper.Gap + top / 2, bottom = Copper.Gap),
            verticalArrangement = Arrangement.spacedBy(Copper.RowGap),
            content = content,
        )
        Text(title, Modifier.padding(start = Copper.Gap).background(Copper.Background).padding(horizontal = 5.dp),
            color = Copper.Accent, style = MaterialTheme.typography.labelSmall)
    }
}


@Composable
fun KeyValue(label: String, value: String, color: Color = Copper.Text) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
        Text(label, Modifier.weight(0.43f), color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
        Text(value, Modifier.weight(0.57f), color = color, textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun StatusIndicator(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(6.dp).background(color))
        Text(label, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun ActionButton(label: String, action: () -> Unit, modifier: Modifier = Modifier,
                 enabled: Boolean = true, primary: Boolean = false) {
    val color = when {
        !enabled -> Copper.Muted
        primary -> Copper.Accent
        else -> Copper.Text
    }
    OutlinedButton(
        onClick = action, modifier = modifier.heightIn(min = Copper.Touch), enabled = enabled,
        shape = Copper.Shape, border = androidx.compose.foundation.BorderStroke(Copper.Stroke,
            if (enabled && primary) Copper.Accent else Copper.Border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) Copper.Accent.copy(alpha = 0.1f) else Color.Transparent,
            disabledContainerColor = Color.Transparent,
        ),

        contentPadding = PaddingValues(horizontal = Copper.RowGap, vertical = Copper.RowGap),
    ) {
        Text(label, color = color, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun ConfigurationInput(label: String, value: String, change: (String) -> Unit, error: String?,
                       enabled: Boolean, keyboard: KeyboardType = KeyboardType.Ascii,
                       transformation: VisualTransformation = VisualTransformation.None,
                       trailing: (@Composable () -> Unit)? = null) {
    val validationMessage: (@Composable () -> Unit)? = if (error == null) null else ({
        Text(error, color = Copper.Error, style = MaterialTheme.typography.bodySmall)
    })
    OutlinedTextField(
        value, change, Modifier.fillMaxWidth(), enabled = enabled, shape = Copper.Shape,
        label = { Text(label, style = MaterialTheme.typography.bodySmall) },
        supportingText = validationMessage,
        isError = error != null, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), visualTransformation = transformation,
        trailingIcon = trailing,
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Copper.Accent,
            unfocusedBorderColor = Copper.Border, focusedLabelColor = Copper.Accent),
    )
}

@Composable
fun SectionDivider() = HorizontalDivider(color = Copper.Border, thickness = Copper.Stroke)

@Composable
internal fun CopperDropdownMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier,
        shape = Copper.Shape, containerColor = Copper.Surface, tonalElevation = 0.dp,
        border = BorderStroke(Copper.Stroke, Copper.Border), content = content,
    )
}

private val eventTime = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
private val fullTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
fun clockLabel(epoch: Long) = eventTime.format(Instant.ofEpochSecond(epoch))
private fun LogEntry.identities(includeIds: Boolean) = listOfNotNull(
    computerId?.let { if (includeIds) "PC ${computerName ?: it} [$it]" else computerName ?: it },
    controllerId?.let { if (includeIds) "ESP ${controllerName ?: it} [$it]" else controllerName ?: it },
).joinToString(" / ").ifEmpty { "GLOBAL" }

fun LogEntry.line() = "${fullTime.format(Instant.ofEpochSecond(time))} ${severity.name} ${source.name} " +
    "${category.name} ${identities(includeIds = true)} $message"

@Composable
fun EventLogRow(entry: LogEntry) {
    val tint = when (entry.severity) {
        Severity.DEBUG -> Copper.Muted
        Severity.INFO -> Copper.Info
        Severity.SUCCESS -> Copper.Success
        Severity.WARN -> Copper.Warning
        Severity.ERROR -> Copper.Error
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("${clockLabel(entry.time)}  ${entry.severity.name}  ${entry.source.name}  ${entry.category.name}",
            color = tint, style = MaterialTheme.typography.labelSmall)

        if (entry.computerId != null || entry.controllerId != null)
            Text(entry.identities(includeIds = false), color = Copper.Muted, style = MaterialTheme.typography.labelSmall)

        Text(entry.message, color = Copper.Text, style = MaterialTheme.typography.bodySmall)
    }
}

enum class NavGlyph { HOST, TERMINAL, FILES, LOGS, SETTINGS }

@Composable
fun BottomNavigationItem(label: String, glyph: NavGlyph, selected: Boolean, enabled: Boolean,
                         modifier: Modifier = Modifier, select: () -> Unit) {
    val tint = if (selected) Copper.Accent else Copper.Muted

    Column(
        modifier.selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = select)
            .heightIn(min = Copper.Touch),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.fillMaxWidth().height(Copper.Stroke).background(if (selected) tint else Copper.Border))
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.size(19.dp)) {
            val scale = size.width / 24f
            fun point(x: Int, y: Int) = Offset(x * scale, y * scale)
            fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(tint, point(x, y), point(a, b), 1.5f * scale)
            fun frame(x: Int, y: Int, width: Int, height: Int) =
                drawRect(tint, point(x, y), Size(width * scale, height * scale), style = Stroke(1.5f * scale))

            when (glyph) {
                NavGlyph.HOST -> { frame(2, 4, 20, 13); line(12, 17, 12, 21); line(7, 21, 17, 21) }
                NavGlyph.TERMINAL -> { frame(2, 4, 20, 16); line(6, 8, 10, 12); line(10, 12, 6, 16); line(12, 16, 18, 16) }
                NavGlyph.FILES -> { frame(2, 8, 20, 12); line(2, 8, 2, 5); line(2, 5, 9, 5); line(9, 5, 12, 8) }
                NavGlyph.LOGS -> { frame(4, 3, 16, 18); line(7, 8, 17, 8); line(7, 12, 17, 12); line(7, 16, 14, 16) }
                NavGlyph.SETTINGS -> {
                    line(3, 6, 21, 6); line(3, 12, 21, 12); line(3, 18, 21, 18)
                    line(8, 3, 8, 9); line(16, 9, 16, 15); line(10, 15, 10, 21)
                }
            }
        }
        Text(label, Modifier.padding(horizontal = 2.dp, vertical = 4.dp), color = tint,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)

        if (!enabled) Text("Soon", color = Copper.Muted,
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
    }
}
