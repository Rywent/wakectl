package dev.wakectl.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.wakectl.data.remote.BrokerSettings
import dev.wakectl.data.remote.DeviceCatalog
import dev.wakectl.data.remote.SshProfile
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class BrokerPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("secure_broker", Context.MODE_PRIVATE)

    private fun loadLegacyBroker(): BrokerSettings? {
        val json = JSONObject(read("configuration") ?: return null)
        return BrokerSettings(json.getString("host"), json.getString("port"), json.getString("username"),
            json.getString("password"), json.getString("device")).also { require(it.validation().isEmpty()) }
    }

    fun loadCatalog(legacyProfiles: () -> List<SshProfile>): DeviceCatalog {
        val saved = read("catalog")
        val (catalog, needsRewrite) = if (saved != null) CatalogJson.decode(saved, legacyProfiles) else {
            CatalogJson.Decoded(DeviceCatalog.migrate(loadLegacyBroker(), legacyProfiles()), needsRewrite = true)
        }
        // Commit generated IDs before returning a migrated catalog to navigation or MQTT.
        if (needsRewrite) saveCatalog(catalog)

        return catalog
    }

    fun saveCatalog(catalog: DeviceCatalog) = write("catalog", CatalogJson.encode(catalog))

    fun loadPairingCode(id: String? = null): String? = read(pairingEntry(id))
    fun savePairingCode(code: String, id: String? = null) = write(pairingEntry(id), code)
    private fun pairingEntry(id: String?) = if (id == null) "esp_pairing" else "esp_pairing.$id"

    private fun read(entry: String): String? {
        val blob = preferences.getString(entry, null) ?: return null
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        require(bytes.size > 12)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(entry, false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))

        return String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }

    private fun write(entry: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(entry, true))
        check(cipher.iv.size == 12)

        val bytes = cipher.iv + cipher.doFinal(value.toByteArray())
        if (!preferences.edit().putString(entry, Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
            throw IOException("Cannot save configuration")
    }

    private fun key(entry: String, create: Boolean): SecretKey {
        val alias = if (entry.startsWith("esp_pairing")) "wakectl.esp_pairing.v1" else ALIAS

        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey) ?: run {
            check(create)

            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
            }.generateKey()
        }
    }

    private companion object {
        const val ALIAS = "wakectl.broker.v1"
    }
}
