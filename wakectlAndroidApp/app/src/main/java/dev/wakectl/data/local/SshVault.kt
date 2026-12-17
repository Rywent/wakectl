package dev.wakectl.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.wakectl.data.remote.SshProfile
import dev.wakectl.data.remote.ssh.SshSecret
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

@Singleton
internal class SshVault @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.getSharedPreferences("ssh_security", Context.MODE_PRIVATE)

    private fun identity(profile: SshProfile, includeUsername: Boolean): String {
        // Host trust is shared across usernames on the same endpoint. Credentials are scoped to one account.
        val scope = if (includeUsername) profile.address("ssh")!! else "${profile.host.lowercase()}:${profile.port.toInt()}"
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()), Base64.NO_WRAP)
    }

    fun fingerprint(profile: SshProfile): String? =
        store.getString("host/${identity(profile, false)}", null)

    @Synchronized
    fun trust(profile: SshProfile, expected: String?, shown: String) {
        if (fingerprint(profile) != expected) throw IOException("Saved host key changed. Reconnect and verify again.")
        if (!store.edit().putString("host/${identity(profile, false)}", shown).commit())
            throw IOException("Could not save the verified host key.")
    }

    fun read(profile: SshProfile): SshSecret? {
        val id = "auth/${identity(profile, true)}"
        val encrypted = store.getString(id, null) ?: return null

        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(id.toByteArray())

        val plain = cipher.doFinal(bytes, 12, bytes.size - 12)

        try {
            val json = JSONObject(plain.decodeToString())
            val key = json.optString("key").takeIf(String::isNotEmpty)?.let { Base64.decode(it, Base64.NO_WRAP) }
            return SshSecret(json.optString("password"), key, json.optString("passphrase"))
        } finally {
            plain.fill(0)
        }
    }

    fun save(profile: SshProfile, secret: SshSecret?) {
        val id = "auth/${identity(profile, true)}"
        val edit = store.edit()

        if (secret == null) edit.remove(id)
        else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            check(cipher.iv.size == 12)
            cipher.updateAAD(id.toByteArray())
            val plain = JSONObject().put("password", secret.password).put("passphrase", secret.passphrase)
                .put("key", secret.privateKey?.let { Base64.encodeToString(it, Base64.NO_WRAP) }.orEmpty())
                .toString().toByteArray()

            try {
                edit.putString(id, Base64.encodeToString(cipher.iv + cipher.doFinal(plain), Base64.NO_WRAP))
            } finally {
                plain.fill(0)
            }
        }

        if (!edit.commit()) throw IOException("Could not update SSH credentials.")
    }

    @Synchronized
    private fun key(create: Boolean): SecretKey {
        val alias = "wakectl.ssh.auth.v1"
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keystore.getKey(alias, null) as? SecretKey) ?: run {
            check(create) { "SSH encryption key is unavailable" }

            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            }.generateKey()
        }
    }
}
