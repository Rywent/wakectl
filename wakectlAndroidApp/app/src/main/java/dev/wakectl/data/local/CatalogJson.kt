package dev.wakectl.data.local

import dev.wakectl.data.remote.*
import org.json.JSONArray
import org.json.JSONObject

internal object CatalogJson {
    data class Decoded(val catalog: DeviceCatalog, val needsRewrite: Boolean)

    fun encode(catalog: DeviceCatalog): String = JSONObject()
        .put("computers", JSONArray(catalog.computers.map {
            JSONObject().put("id", it.id).put("name", it.name).put("mac", it.mac).put("lan", it.localIp)
                .put("probe", it.probePort).put("controller", it.controllerId).put("protocol", it.protocol.name).put("synced", it.synced)
                .put("agentAddress", it.agentAddress)
        }))
        .put("controllers", JSONArray(catalog.controllers.map {
            JSONObject().put("id", it.id).put("name", it.name).put("topic", it.topic).put("broker", it.brokerId)
        }))
        .put("brokers", JSONArray(catalog.brokers.map {
            JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("port", it.port)
                .put("user", it.username).put("password", it.password)
        }))
        .put("connectionProfiles", JSONArray(catalog.connectionProfiles.map {
            JSONObject().put("id", it.id).put("kind", it.kind.name).put("computer", it.computerId)
                .put("host", it.endpoint.host).put("user", it.endpoint.username).put("port", it.endpoint.port)
        }))
        .toString()

    fun decode(text: String, legacyProfiles: () -> List<SshProfile>): Decoded {
        val json = JSONObject(text)
        val catalog = DeviceCatalog(
            computers = json.entries("computers") {
                val ssh = optJSONObject("ssh")?.let { SshProfile(it.getString("host"), it.getString("user"), it.getString("port")) }
                Computer(
                    id = getString("id"),
                    name = getString("name"),
                    mac = getString("mac"),
                    localIp = getString("lan"),
                    probePort = getString("probe"),
                    controllerId = optString("controller").takeIf(String::isNotEmpty),
                    ssh = ssh,
                    protocol = TargetProtocol.valueOf(getString("protocol")),
                    synced = optBoolean("synced"),
                    agentAddress = optString("agentAddress"),
                )
            },
            controllers = json.entries("controllers") {
                Controller(getString("id"), getString("name"), getString("topic"), optString("broker").takeIf(String::isNotEmpty))
            },
            brokers = json.entries("brokers") {
                MqttBroker(getString("id"), getString("name"), getString("host"), getString("port"),
                    getString("user"), getString("password"))
            },
        )

        // An empty array records a completed migration. Importing again would restore deleted profiles.
        if (!json.has("connectionProfiles"))
            return Decoded(catalog.importConnectionProfiles(legacyProfiles()), needsRewrite = true)

        val profiles = json.entries("connectionProfiles") {
            ConnectionProfile(getString("id"), ConnectionKind.valueOf(getString("kind")),
                optString("computer").takeIf(String::isNotEmpty),
                SshProfile(getString("host"), getString("user"), getString("port")))
        }

        return Decoded(catalog.withConnectionProfiles(profiles), needsRewrite = false)
    }

    private fun <T> JSONObject.entries(key: String, read: JSONObject.() -> T): List<T> =
        with(getJSONArray(key)) { List(length()) { getJSONObject(it).read() } }
}
