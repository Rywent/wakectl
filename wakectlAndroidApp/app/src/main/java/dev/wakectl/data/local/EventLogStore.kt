package dev.wakectl.data.local

import android.content.Context
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONObject

enum class Severity { DEBUG, INFO, SUCCESS, WARN, ERROR }
enum class Source { APP, MQTT, ESP32, SSH }
enum class Category { GENERAL, CONFIGURATION, CONNECTION, STATUS, POWER }
data class LogEntry(
    val time: Long,
    val severity: Severity,
    val source: Source,
    val message: String,
    val category: Category = Category.GENERAL,
    val computerId: String? = null,
    val computerName: String? = null,
    val controllerId: String? = null,
    val controllerName: String? = null,
)

class EventLogStore @Inject constructor(@ApplicationContext context: Context) {
    private val file = AtomicFile(File(context.filesDir, "event-log.json"))

    fun load(): List<LogEntry> {
        val bytes = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return emptyList()
        }

        val entries = JSONArray(bytes.decodeToString())
        return (maxOf(0, entries.length() - maxEntries) until entries.length()).map { index ->
            val event = entries.getJSONObject(index)
            LogEntry(event.getLong("time"), Severity.valueOf(event.getString("level")),
                Source.valueOf(event.getString("source")), event.getString("message"),
                Category.valueOf(event.optString("category", Category.GENERAL.name)),
                event.optString("computerId").takeIf(String::isNotEmpty),
                event.optString("computerName").takeIf(String::isNotEmpty),
                event.optString("controllerId").takeIf(String::isNotEmpty),
                event.optString("controllerName").takeIf(String::isNotEmpty))
        }
    }

    fun save(events: List<LogEntry>) {
        val entries = JSONArray()
        events.forEach { event ->
            entries.put(JSONObject().put("time", event.time).put("level", event.severity.name)
                .put("source", event.source.name).put("message", event.message).put("category", event.category.name)
                .put("computerId", event.computerId).put("computerName", event.computerName)
                .put("controllerId", event.controllerId).put("controllerName", event.controllerName))
        }

        val stream = file.startWrite()
        try {
            stream.write(entries.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    companion object {
        const val maxEntries = 3000
    }
}
