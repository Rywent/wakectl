package dev.wakectl.presentation.screens.hosts

import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class SystemField(val label: String, val value: String)
internal data class SystemGroup(
    val title: String?,
    val fields: List<SystemField> = emptyList(),
    val flags: List<String> = emptyList(),
)
internal data class SystemCategory(
    val title: String,
    val summary: String?,
    val groups: List<SystemGroup>,
    val note: String? = null,
) {
    fun clipboardText(headingLevel: Int = 1): String = buildString {
        val heading = "#".repeat(headingLevel)
        appendLine("$heading ${title.markdownLine()}")
        appendLine()
        if (groups.isEmpty() && note == null) appendLine("No information reported")
        groups.forEachIndexed { index, group ->
            if (index > 0) appendLine()
            group.title?.let {
                appendLine("$heading# ${it.markdownLine()}")
                appendLine()
            }
            group.fields.forEach { appendMarkdownField(it) }
            if (group.flags.isNotEmpty()) {
                if (group.fields.isNotEmpty()) appendLine()
                appendLine(group.flags.joinToString(", ") { flag ->
                    if (flag.any { it == '`' || it == '\n' || it == '\r' }) flag.markdownLine() else "`$flag`"
                })
            }
        }
        note?.let {
            if (groups.isNotEmpty()) appendLine()
            appendLine(it.markdownLine())
        }
    }.trimEnd()
}
internal data class SystemDetails(val overview: List<SystemField>, val categories: List<SystemCategory>) {
    fun clipboardText(): String = buildString {
        appendLine("# SYSTEM INFORMATION")
        appendLine()
        overview.forEach { appendMarkdownField(it) }
        if (categories.isNotEmpty()) {
            appendLine()
            append(categories.joinToString("\n\n") { it.clipboardText(headingLevel = 2) })
        }
    }.trimEnd()
}

private fun StringBuilder.appendMarkdownField(field: SystemField) {
    val label = field.label.markdownLine()
    val values = field.value.lineSequence().filter(String::isNotBlank).toList()
    if (values.size <= 1) {
        appendLine("- **$label:** ${values.firstOrNull()?.markdownLine() ?: "—"}")
    } else {
        appendLine("- **$label:**")
        values.forEach { appendLine("  - ${it.markdownLine()}") }
    }
}

private fun String.markdownLine(): String = buildString {
    for (character in this@markdownLine) {
        when (character) {
            '\r', '\n' -> append(' ')
            '\\', '`', '*', '_', '[', ']', '<', '>', '~' -> append('\\').append(character)
            else -> append(character)
        }
    }
}

internal fun decodeSystemInformation(json: JSONObject): SystemDetails {
    val host = json.getJSONObject("hostInformation")
    val os = json.getJSONObject("osInformation")
    val cpu = json.getJSONObject("cpuInformation")
    val memory = json.getJSONObject("memoryInformation")
    val motherboard = json.optJSONObject("motherboardInformation")
    val firmware = json.optJSONObject("firmwareInformation")
    val gpus = json.objects("gpus")
    val disks = json.objects("disks")
    val interfaces = json.objects("networkInterfaces")
    val osName = os.text("distribution") ?: os.text("operatingSystem")
    val cpuName = cpu.text("model")
    val features = cpu.strings("features")
    val memoryModules = memory.objects("modules")
    val installedMemory = installedMemory(memoryModules)
    val memorySize = bytes(installedMemory ?: memory.number("totalBytes"))
    val gpuModels = gpus.mapNotNull { it.text("model") }.joinToString("\n").takeIf(String::isNotEmpty)
    val diskSizes = disks.filter { it.text("mediaType") !in listOf("RAM", "Optical") }
        .mapNotNull { bytes(it.number("capacityBytes")?.takeIf { capacity -> capacity > 0 }) }
        .joinToString("\n").takeIf(String::isNotEmpty)

    return SystemDetails(
        overview = listOf(
            SystemField("OS", osName ?: "—"),
            SystemField("CPU", cpuName ?: "—"),
            SystemField("GPU", gpuModels ?: "—"),
            SystemField("Memory", memorySize ?: "—"),
            SystemField("Disks", diskSizes ?: "—"),
        ),
        categories = listOf(
            category("HOST", host.text("hostName"), fields(
                "Hostname" to host.text("hostName"),
                "Boot time" to localTime(host.text("bootTime")),
                "Manufacturer" to host.text("manufacturer"),
                "Model" to host.text("model"),
                "Virtualization" to host.text("virtualizationType"),
            )),
            category("OPERATING SYSTEM", osName, fields(
                "System" to os.text("operatingSystem"),
                "Distribution" to os.text("distribution"),
                "Version" to os.text("version"),
                "Kernel" to os.text("kernelVersion"),
                "Architecture" to os.text("osArchitecture"),
            )),
            category("PROCESSOR", cpuName, fields(
                "Manufacturer" to cpu.text("manufacturer"),
                "Model" to cpuName,
                "Architecture" to cpu.text("architecture"),
                "Family" to cpu.text("family"),
                "Model ID" to cpu.text("modelId"),
                "Stepping" to cpu.text("stepping"),
                "Sockets" to cpu.text("socketCount"),
                "Physical cores" to cpu.text("physicalCoreCount"),
                "Logical processors" to cpu.text("logicalProcessorCount"),
                "Min frequency" to frequency(cpu.number("minFrequencyHz")),
                "Base frequency" to frequency(cpu.number("baseFrequencyHz")),
                "Max frequency" to frequency(cpu.number("maxFrequencyHz")),
                "L1 cache" to bytes(cpu.number("l1CacheBytes")),
                "L2 cache" to bytes(cpu.number("l2CacheBytes")),
                "L3 cache" to bytes(cpu.number("l3CacheBytes")),
            )),
            memoryCategory(memory, memoryModules, installedMemory, memorySize),
            SystemCategory("GRAPHICS", count(gpus, "adapter"), gpus.map {
                SystemGroup(it.text("model") ?: it.text("deviceId"), fields(
                    "Device ID" to it.text("deviceId"),
                    "Manufacturer" to it.text("manufacturer"),
                    "Video memory" to bytes(it.number("videoMemoryBytes")),
                    "Driver" to it.text("driverVersion"),
                ))
            }),
            SystemCategory("STORAGE", count(disks, "device"), disks.map {
                val name = it.text("name") ?: it.text("deviceId")
                SystemGroup(name, fields(
                    "Device ID" to it.text("deviceId")?.takeUnless { id -> id == name },
                    "Model" to it.text("model"),
                    "Media" to it.text("mediaType"),
                    "Capacity" to bytes(it.number("capacityBytes")),
                    "Interface" to it.text("interfaceType"),
                ))
            }),
            SystemCategory("NETWORK", count(interfaces, "interface"), interfaces.map {
                val name = it.text("name") ?: it.text("interfaceId")
                SystemGroup(name, fields(
                    "Interface ID" to it.text("interfaceId")?.takeUnless { id -> id == name },
                    "Type" to it.text("interfaceType"),
                    "MAC" to it.text("macAddress"),
                    "IP addresses" to it.strings("ipAddresses").joinToString("\n").takeIf(String::isNotEmpty),
                    "MTU" to it.text("mtu"),
                    "Link speed" to linkSpeed(it.number("linkSpeedBitsPerSecond")),
                ))
            }),
            category("MOTHERBOARD", motherboard?.text("model"), fields(
                "Manufacturer" to motherboard?.text("manufacturer"),
                "Model" to motherboard?.text("model"),
                "Revision" to motherboard?.text("version"),
                "Chipset" to motherboard?.text("chipset"),
            )),
            category("FIRMWARE", firmware?.text("bootMode"), fields(
                "Manufacturer" to firmware?.text("manufacturer"),
                "Version" to firmware?.text("version"),
                "Release date" to firmware?.text("releaseDate"),
                "Boot mode" to firmware?.text("bootMode"),
            )),
        ) + listOfNotNull(cpuFeaturesCategory(features)),
    )
}

private fun memoryCategory(memory: JSONObject, modules: List<JSONObject>, installedMemory: Long?, summary: String?): SystemCategory {
    val type = memory.text("type") ?: modules.mapNotNull { it.text("type") }
        .distinct().joinToString(", ").takeIf(String::isNotEmpty)
    val rate = memory.number("dataRateMegatransfersPerSecond")
    val count = memory.text("moduleCount")
    val totals = fields(
        "Installed RAM" to bytes(installedMemory),
        "RAM visible to OS" to bytes(memory.number("totalBytes")),
        "Type" to (type ?: "Not reported"),
        "Configured data rate" to (dataRate(rate) ?: "Not reported"),
        "DDR I/O clock (approx.)" to ddrClock(type, rate),
        "Installed modules" to (count ?: "Not reported"),
    )
    val moduleGroups = modules.mapIndexedNotNull { index, module ->
        val moduleType = module.text("type")
        val configuredRate = module.number("configuredDataRateMegatransfersPerSecond")
        val moduleFields = fields(
            "Capacity" to bytes(module.number("capacityBytes")),
            "Type" to moduleType,
            "Form factor" to module.text("formFactor"),
            "Manufacturer" to module.text("manufacturer"),
            "Part number" to module.text("partNumber"),
            "Rated data rate" to dataRate(module.number("ratedDataRateMegatransfersPerSecond")),
            "Configured data rate" to dataRate(configuredRate),
            "DDR I/O clock (approx.)" to ddrClock(moduleType, configuredRate),
        )
        val slot = module.text("slot")
        if (slot == null && moduleFields.isEmpty()) null
        else SystemGroup(slot ?: "Module ${index + 1}", moduleFields)
    }
    val note = if (type == null && rate == null && count == null && moduleGroups.isEmpty())
        "HostAgent could not read RAM module details. On Linux, check dmidecode and access to SMBIOS."
    else null
    return SystemCategory("MEMORY", summary, listOf(SystemGroup(null, totals)) + moduleGroups, note)
}

private fun installedMemory(modules: List<JSONObject>): Long? {
    if (modules.isEmpty()) return null
    var total = 0L
    for (module in modules) {
        val capacity = module.number("capacityBytes") ?: return null
        if (capacity <= 0 || capacity > Long.MAX_VALUE - total) return null
        total += capacity
    }
    return total
}

private fun dataRate(rate: Long?) = rate?.takeIf { it > 0 }?.let { "$it MT/s" }

private fun ddrClock(type: String?, rate: Long?): String? =
    if (type in listOf("DDR", "DDR2", "DDR3", "DDR4", "DDR5") && rate != null && rate > 0)
        decimal(rate / 2.0, "MHz")
    else null

private fun category(title: String, summary: String?, fields: List<SystemField>) =
    SystemCategory(title, summary, if (fields.isEmpty()) emptyList() else listOf(SystemGroup(null, fields)))

private fun fields(vararg values: Pair<String, String?>) =
    values.mapNotNull { (label, value) -> value?.let { SystemField(label, it) } }

private fun count(items: List<JSONObject>, name: String) =
    items.size.takeIf { it > 0 }?.let { "$it $name${if (it == 1) "" else "s"}" }

private fun JSONObject.text(key: String) = when (val value = opt(key)) {
    is String -> value.takeIf(String::isNotBlank)
    is Number -> value.toString()
    else -> null
}

private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toLong()

private fun JSONObject.objects(key: String) = optJSONArray(key)?.let { array ->
    (0 until array.length()).mapNotNull(array::optJSONObject)
}.orEmpty()

private fun JSONObject.strings(key: String) = optJSONArray(key)?.let { array ->
    (0 until array.length()).mapNotNull { (array.opt(it) as? String)?.takeIf(String::isNotBlank) }
}.orEmpty()

private fun bytes(value: Long?): String? = value?.let {
    when {
        it >= (1L shl 40) -> decimal(it / (1L shl 40).toDouble(), "TiB")
        it >= (1L shl 30) -> decimal(it / (1L shl 30).toDouble(), "GiB")
        it >= (1L shl 20) -> decimal(it / (1L shl 20).toDouble(), "MiB")
        it >= (1L shl 10) -> decimal(it / (1L shl 10).toDouble(), "KiB")
        else -> "$it B"
    }
}

private fun frequency(value: Long?): String? = value?.let {
    if (it >= 1_000_000_000) decimal(it / 1_000_000_000.0, "GHz") else decimal(it / 1_000_000.0, "MHz")
}

private fun linkSpeed(value: Long?): String? = value?.let {
    if (it >= 1_000_000_000) decimal(it / 1_000_000_000.0, "Gb/s") else decimal(it / 1_000_000.0, "Mb/s")
}

private fun decimal(value: Double, unit: String) =
    String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.') + " " + unit

private val bootDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
private fun localTime(value: String?): String? = value?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(bootDateFormat) }.getOrDefault(it)
}
