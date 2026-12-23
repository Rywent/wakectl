package dev.wakectl.presentation.screens.monitoring

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.wakectl.ui.theme.Copper
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow

@Composable
internal fun MonitoringPlot(chart: MonitoringChart, samples: List<MonitoringSample>) {
    val colors = listOf(Copper.Accent, Copper.Info)
    val ids = chart.series.map { it.id }
    val visibleSeries = chart.series.withIndex().filter { (_, series) ->
        series.value != null || samples.any { series.id in it.values }
    }.ifEmpty { chart.series.withIndex().take(1) }
    var selectedTime by remember(ids) { mutableStateOf<Long?>(null) }
    val currentSamples by rememberUpdatedState(samples)
    val values = ids.flatMap { id -> samples.mapNotNull { it.values[id] } }
    val selected = selectedTime?.let { time -> samples.firstOrNull { it.time == time } }

    visibleSeries.forEach { (index, series) ->
        val value = if (selected == null) series.value else selected.values[series.id]
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
            Box(Modifier.size(6.dp).background(colors[index]))
            Text(series.label, Modifier.weight(1f), color = Copper.Muted, style = MaterialTheme.typography.bodySmall)
            Text(value?.let(chart.unit::format) ?: "—", color = Copper.Text,
                style = MaterialTheme.typography.labelLarge)
        }
    }

    if (values.isEmpty()) {
        PlotAxisLabel("Waiting for graph data")
        return
    }

    val (min, max) = chartRange(chart.unit, values)
    val latest = samples.last().time
    val from = latest - MonitoringWindowMs
    val height = 116.dp

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Copper.RowGap)) {
        Column(Modifier.height(height).widthIn(max = 100.dp),
            verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
            PlotAxisLabel(chart.unit.format(max))
            PlotAxisLabel(chart.unit.format((max + min) / 2))
            PlotAxisLabel(chart.unit.format(min))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Canvas(Modifier.fillMaxWidth().height(height)
                .background(Copper.Background).border(Copper.Stroke, Copper.Border)
                .pointerInput(ids) {
                    detectTapGestures { point ->
                        val time = findSampleTime(currentSamples, point.x.toDouble() / size.width)
                        selectedTime = time?.takeUnless { it == selectedTime }
                    }
                }) {
                val grid = Copper.Stroke.toPx()
                val line = 2.dp.toPx()
                for (index in 1..3) {
                    val x = size.width * index / 4
                    drawLine(Copper.Border, Offset(x, 0f), Offset(x, size.height), grid)
                }
                drawLine(Copper.Border, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), grid)

                fun sampleX(time: Long): Float =
                    line + (size.width - 2 * line) * (time - from).toFloat() / MonitoringWindowMs

                clipRect {
                    if (selected != null) {
                        val x = sampleX(selected.time)
                        drawLine(Copper.Muted, Offset(x, 0f), Offset(x, size.height), grid)
                    }
                    visibleSeries.forEach { (index, series) ->
                        var previous: Offset? = null
                        var previousTime = 0L
                        for (sample in samples) {
                            val value = sample.values[series.id]
                            if (value == null) {
                                previous = null
                                continue
                            }
                            val y = line + (size.height - 2 * line) *
                                ((max - value) / (max - min)).toFloat().coerceIn(0f, 1f)
                            val point = Offset(sampleX(sample.time), y)
                            if (previous != null && sample.time - previousTime <= MonitoringIntervalMs * 2) {
                                drawLine(colors[index], previous, point, line, cap = StrokeCap.Butt)
                            }
                            if (previous == null || sample.time - previousTime > MonitoringIntervalMs * 2 || sample == selected) {
                                val marker = if (sample == selected) line * 2 else line
                                drawRect(colors[index], point - Offset(marker / 2, marker / 2), Size(marker, marker))
                            }
                            previous = point
                            previousTime = sample.time
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth()) {
                PlotAxisLabel("−2 min", Modifier.align(Alignment.CenterStart))
                PlotAxisLabel("−1 min", Modifier.align(Alignment.Center))
                PlotAxisLabel("Latest", Modifier.align(Alignment.CenterEnd))
            }
        }
    }
    val inspectionLabel = when {
        selected == null -> "Tap a point to inspect"
        selected.time == latest -> "Selected: latest sample"
        else -> "Selected: ${(latest - selected.time) / 1000} s before latest"
    }
    PlotAxisLabel(inspectionLabel)
}

internal fun findSampleTime(samples: List<MonitoringSample>, fraction: Double): Long? {
    val last = samples.lastOrNull()?.time ?: return null
    val target = last - ((1 - fraction.coerceIn(0.0, 1.0)) * MonitoringWindowMs).toLong()
    return samples.minByOrNull { abs(it.time - target) }?.time
        ?.takeIf { abs(it - target) <= MonitoringIntervalMs / 2 }
}

internal fun chartRange(unit: ChartUnit, values: List<Double>): Pair<Double, Double> = when (unit) {
    ChartUnit.PERCENT -> 0.0 to 100.0
    ChartUnit.BYTES_PER_SECOND -> 0.0 to 2.0.pow(ceil(log2(values.max().coerceAtLeast(1024.0))))
    ChartUnit.CELSIUS -> {
        val low = minOf(floor(values.min() / 10) * 10, 0.0)
        low to maxOf(ceil(values.max() / 10) * 10, low + 10)
    }
}

@Composable
private fun PlotAxisLabel(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier, color = Copper.Muted, style = MaterialTheme.typography.labelSmall)
}
