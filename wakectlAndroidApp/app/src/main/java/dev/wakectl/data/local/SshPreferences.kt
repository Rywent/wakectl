package dev.wakectl.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.wakectl.data.remote.SshProfile
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray

@Singleton
class SshPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val preferences = context.getSharedPreferences("remote_access", Context.MODE_PRIVATE)

    // Both formats predate computer IDs. Only the device catalog can assign these endpoints to computers.
    fun loadLegacyProfiles(): List<SshProfile> {
        val catalog = preferences.getString("profiles", null)

        if (catalog != null) {
            val array = JSONArray(catalog)
            return List(array.length()) { index ->
                val row = array.getJSONObject(index)
                SshProfile(row.getString("host"), row.getString("username"), row.getString("port"))
            }.filter { it.address("ssh") != null }
        }

        return listOf("profile", "CUSTOM", "NETBIRD").mapNotNull { prefix ->
            val host = preferences.getString("$prefix.host", null) ?: return@mapNotNull null
            SshProfile(host, preferences.getString("$prefix.username", "").orEmpty(),
                preferences.getString("$prefix.port", "22").orEmpty()).takeIf { it.address("ssh") != null }
        }.distinct()
    }
}
