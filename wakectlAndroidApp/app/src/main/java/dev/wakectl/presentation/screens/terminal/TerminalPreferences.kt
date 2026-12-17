package dev.wakectl.presentation.screens.terminal

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONObject

internal data class Snippet(val title: String, val command: String)

internal class TerminalPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("terminal_settings", Context.MODE_PRIVATE)

    var fontSize: Int
        get() = prefs.getInt("font", 15).coerceIn(FontSizeRange)
        set(value) { prefs.edit().putInt("font", value.coerceIn(FontSizeRange)).apply() }

    var historyKib: Int
        get() = prefs.getInt("history", 512).coerceIn(64, 4096)
        set(value) { prefs.edit().putInt("history", value.coerceIn(64, 4096)).apply() }

    var keepalive: Int
        get() = prefs.getInt("keepalive", 30).coerceIn(0, 300)
        set(value) { prefs.edit().putInt("keepalive", value.coerceIn(0, 300)).apply() }

    var autoReconnect: Boolean
        get() = prefs.getBoolean("reconnect", false)
        set(value) { prefs.edit().putBoolean("reconnect", value).apply() }

    var light: Boolean
        get() = prefs.getBoolean("light", false)
        set(value) { prefs.edit().putBoolean("light", value).apply() }

    var keys: List<String>
        get() = prefs.getString("keys", null)?.split('|')?.map { if (it == "PIPE") "|" else it }
            ?.filter { it in DefaultKeys }?.distinct() ?: DefaultKeys
        set(value) { prefs.edit().putString("keys", value.joinToString("|") { if (it == "|") "PIPE" else it }).apply() }

    var snippets: List<Snippet>
        get() = runCatching {
            val array = JSONArray(prefs.getString("snippets", null) ?: return Defaults)
            List(array.length()) { index ->
                val row = array.getJSONObject(index)
                Snippet(row.getString("title"), row.getString("command"))
            }
        }.getOrDefault(Defaults)
        set(value) {
            val array = JSONArray()
            value.forEach { array.put(JSONObject().put("title", it.title).put("command", it.command)) }
            prefs.edit().putString("snippets", array.toString()).apply()
        }

    companion object {
        val FontSizeRange = 3..32
        val DefaultKeys = listOf("ESC", "TAB", "CTRL", "ALT", "SHIFT", "↑", "↓", "←", "→",
            "HOME", "END", "PGUP", "PGDN", "/", "|", "~", "-") + (1..12).map { "F$it" }

        private val Defaults = listOf(
            Snippet("System uptime", "uptime"), Snippet("Memory usage", "free -h"),
            Snippet("Disk usage", "df -h"), Snippet("Docker containers", "docker ps"),
            Snippet("System logs", "journalctl -n 50"), Snippet("Network interfaces", "ip addr"),
        )
    }
}
