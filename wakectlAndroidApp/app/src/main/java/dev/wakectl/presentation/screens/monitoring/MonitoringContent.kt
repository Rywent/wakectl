package dev.wakectl.presentation.screens.monitoring

import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale

internal const val NetworkSectionTitle = "NETWORK"

internal data class MonitoringSnapshot(val timestamp: Instant, val sections: List<MonitoringSection>)
internal data class MonitoringSection(val title: String, val blocks: List<MonitoringBlock>)
internal data class MonitoringBlock(
    val title: String? = null,
    val readings: List<Pair<String, String>> = emptyList(),
    val chart: MonitoringChart? = null,
    val collapsible: Boolean = false,
    val networkKind: NetworkInterfaceKind? = null,
)
internal data class MonitoringChart(val unit: ChartUnit, val series: List<MonitoringSeries>)
internal data class MonitoringSeries(val id: String, val label: String, val value: Double?)

internal enum class NetworkInterfaceKind(val label: String) {
    PHYSICAL("PHYSICAL"),
    VIRTUAL("VIRTUAL"),
    UNKNOWN("UNKNOWN TYPE");

    companion object {
        fun fromVirtualFlag(isVirtual: Boolean?) = when (isVirtual) {
            true -> VIRTUAL
            false -> PHYSICAL
            null -> UNKNOWN
        }
    }
}

internal enum class ChartUnit {
    PERCENT, BYTES_PER_SECOND, CELSIUS;

    fun format(value: Double) = when (this) {
        PERCENT -> "${decimal(value)}%"
        BYTES_PER_SECOND -> "${size(value)}/s"
        CELSIUS -> "${decimal(value)} °C"
    }
}

internal fun decodeMonitoring(json: JSONObject): MonitoringSnapshot {
    val timestamp = try {
        OffsetDateTime.parse(json.getString("timestamp")).toInstant()
    } catch (_: DateTimeParseException) {
        throw JSONException("Invalid monitoring timestamp.")
    }
    val cpu = json.optJSONObject("cpu")
    val memory = json.optJSONObject("memory")
    val disks = json.optJSONObject("disks")
    val temperatures = json.objects("temperatures").mapNotNull { sensor ->
        sensor.number("temperatureCelsius")?.let { sensor to it }
    }

    return MonitoringSnapshot(timestamp, listOf(
        MonitoringSection("CPU", cpu?.let(::cpuBlocks).orEmpty()),
        MonitoringSection("MEMORY", listOfNotNull(memory?.let {
            MonitoringBlock(
                readings = readings(
                    "RAM used" to capacity(it, "usedBytes", "totalBytes"),
                    "RAM available" to it.number("availableBytes")?.let(::size),
                    "Swap used" to capacity(it, "swapUsedBytes", "swapTotalBytes"),
                ),
                chart = chart(ChartUnit.PERCENT, MonitoringSeries("ram", "RAM utilization",
                    usagePercent(it.number("usedBytes"), it.number("totalBytes")))),
            )
        })),
        MonitoringSection("GRAPHICS", json.objects("gpus").mapNotNull { gpu ->
            val id = gpu.label("deviceId") ?: return@mapNotNull null
            val usage = gpu.percent("usagePercent")
            val engineUsage = gpu.percent("busiestEngineUsagePercent")
            MonitoringBlock(
                title = id,
                readings = readings(
                    "Video memory" to capacity(gpu, "videoMemoryUsedBytes", "videoMemoryTotalBytes"),
                    "Core clock" to frequency(gpu.number("coreFrequencyHz")),
                    "Memory clock" to frequency(gpu.number("memoryFrequencyHz")),
                    "Power" to gpu.number("powerWatts")?.let { "${decimal(it)} W" },
                    "Fan" to gpu.number("fanSpeedRpm")?.let { "${decimal(it)} RPM" },
                ),
                chart = chart(ChartUnit.PERCENT,
                    MonitoringSeries("gpu:$id", "Utilization", usage),
                    MonitoringSeries("gpu:$id:engine", "Busiest engine", engineUsage),
                ),
            )
        }),
        MonitoringSection("STORAGE", disks?.objects("drives").orEmpty().mapNotNull { drive ->
            val id = drive.label("deviceId") ?: return@mapNotNull null
            MonitoringBlock(
                title = id,
                readings = readings(
                    "Activity" to drive.percent("utilizationPercent")?.let(ChartUnit.PERCENT::format),
                    "Read IOPS" to drive.number("readOperationsPerSecond")?.let(::decimal),
                    "Write IOPS" to drive.number("writeOperationsPerSecond")?.let(::decimal),
                ),
                chart = chart(ChartUnit.BYTES_PER_SECOND,
                    MonitoringSeries("disk:$id:read", "Read", drive.number("readBytesPerSecond")),
                    MonitoringSeries("disk:$id:write", "Write", drive.number("writeBytesPerSecond")),
                ),
            )
        } + disks?.objects("volumes").orEmpty().mapNotNull { volume ->
            val mount = volume.label("mountPoint") ?: return@mapNotNull null
            MonitoringBlock(title = mount, readings = readings(
                "Used" to capacity(volume, "usedBytes", "totalBytes"),
                "Available" to volume.number("availableBytes")?.let(::size),
            ))
        }),
        MonitoringSection(NetworkSectionTitle, json.optJSONObject("network")?.objects("interfaces").orEmpty().mapNotNull { network ->
            val id = network.label("interfaceId") ?: return@mapNotNull null
            MonitoringBlock(
                title = id,
                networkKind = NetworkInterfaceKind.fromVirtualFlag(network.opt("isVirtual") as? Boolean),
                readings = readings(
                    "Total received" to network.number("totalReceivedBytes")?.let(::size),
                    "Total sent" to network.number("totalSentBytes")?.let(::size),
                ),
                chart = chart(ChartUnit.BYTES_PER_SECOND,
                    MonitoringSeries("net:$id:rx", "Receive", network.number("receivedBytesPerSecond")),
                    MonitoringSeries("net:$id:tx", "Send", network.number("sentBytesPerSecond")),
                ),
            )
        }.sortedBy { it.networkKind }),
        MonitoringSection("TEMPERATURES", if (temperatures.isEmpty()) emptyList() else listOf(
            MonitoringBlock(
                readings = temperatures.map { (sensor, value) ->
                    val label = sensor.label("name") ?: sensor.label("sensorId") ?: "Sensor"
                    label to ChartUnit.CELSIUS.format(value)
                },
                chart = chart(ChartUnit.CELSIUS, MonitoringSeries("temperature", "Highest sensor reading",
                    temperatures.maxOf { it.second })),
            ),
        )),
    ))
}

private fun cpuBlocks(cpu: JSONObject): List<MonitoringBlock> {
    val processors = cpu.objects("logicalProcessors").mapNotNull { processor ->
        val index = processor.optInt("index", -1)
        val usage = processor.percent("usagePercent") ?: return@mapNotNull null
        if (index < 0) return@mapNotNull null
        val clock = frequency(processor.number("currentFrequencyHz"))
        "CPU $index" to listOfNotNull(ChartUnit.PERCENT.format(usage), clock).joinToString(" · ")
    }
    return listOfNotNull(
        MonitoringBlock(
            readings = readings("Clock" to frequency(cpu.number("currentFrequencyHz"))),
            chart = chart(ChartUnit.PERCENT, MonitoringSeries("cpu", "Utilization", cpu.percent("usagePercent"))),
        ),
        processors.takeIf { it.isNotEmpty() }?.let {
            MonitoringBlock("Logical processors (${it.size})", it, collapsible = true)
        },
    )
}

private fun chart(unit: ChartUnit, vararg series: MonitoringSeries) = MonitoringChart(unit, series.toList())

private fun readings(vararg fields: Pair<String, String?>): List<Pair<String, String>> =
    fields.mapNotNull { (label, value) -> value?.let { label to it } }

private fun JSONObject.objects(key: String) = optJSONArray(key)?.let { array ->
    (0 until array.length()).mapNotNull(array::optJSONObject)
}.orEmpty()

private fun JSONObject.label(key: String) = (opt(key) as? String)?.takeIf(String::isNotBlank)

private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toDouble()?.takeIf(Double::isFinite)

private fun JSONObject.percent(key: String) = number(key)?.takeIf { it in 0.0..100.0 }

internal fun usagePercent(used: Double?, total: Double?): Double? =
    if (used != null && total != null && total > 0.0 && used in 0.0..total) used / total * 100.0 else null

private fun capacity(json: JSONObject, used: String, total: String): String? {
    val max = json.number(total) ?: return null
    if (max == 0.0) return null
    val current = json.number(used) ?: return size(max)
    return "${size(current)} / ${size(max)}"
}

private fun frequency(hertz: Double?) = hertz?.let {
    if (it >= 1e9) "${decimal(it / 1e9)} GHz" else "${decimal(it / 1e6)} MHz"
}

private fun size(bytes: Double): String = when {
    bytes >= 1_099_511_627_776.0 -> "${decimal(bytes / 1_099_511_627_776.0)} TiB"
    bytes >= 1_073_741_824.0 -> "${decimal(bytes / 1_073_741_824.0)} GiB"
    bytes >= 1_048_576.0 -> "${decimal(bytes / 1_048_576.0)} MiB"
    bytes >= 1024.0 -> "${decimal(bytes / 1024.0)} KiB"
    else -> "${decimal(bytes)} B"
}

private fun decimal(value: Double) = String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
