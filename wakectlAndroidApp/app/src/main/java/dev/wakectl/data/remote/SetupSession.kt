package dev.wakectl.data.remote

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal class SetupSession private constructor(
    val ssid: String,
    val password: String,
    private val requestKey: ByteArray,
    private val responseKey: ByteArray,
) {
    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(requestKey, "AES"))
        check(cipher.iv.size == NonceSize)

        return cipher.iv + cipher.doFinal(plain)
    }

    fun open(body: ByteArray, request: ByteArray): ByteArray {
        require(body.size >= NonceSize + 16)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(responseKey, "AES"), GCMParameterSpec(128, body, 0, NonceSize))
        cipher.updateAAD(request, 0, NonceSize)

        return cipher.doFinal(body, NonceSize, body.size - NonceSize)
    }

    companion object {
        const val NonceSize = 12
        private val PairingCode = Regex("[0-9a-f]{64}")
        private val NetworkName = Regex("Wakectl-([0-9a-f]{16})([0-9a-f]{8})")
        private const val Alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun parsePairingCode(input: String): String? =
            input.substringAfterLast(':').trim().removePrefix("PAIR INFO ")
                .filterNot { it.isWhitespace() || it == '-' }.lowercase()
                .takeIf(PairingCode::matches)

        fun isSetupNetwork(ssid: String): Boolean = NetworkName.matches(ssid)

        fun discover(ssid: String, code: String): SetupSession? {
            if (!PairingCode.matches(code)) return null

            val match = NetworkName.matchEntire(ssid) ?: return null
            val (salt, tag) = match.destructured

            val session = decodeHex(salt)
            val hmac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(decodeHex(code), "HmacSHA256")) }
            fun derive(purpose: Char) = hmac.doFinal(byteArrayOf(purpose.code.toByte()) + session)

            if (!MessageDigest.isEqual(decodeHex(tag), derive('s').copyOf(4))) return null

            val pass = derive('p').take(8).joinToString("") { Alphabet[it.toInt() and 31].toString() }

            return SetupSession(ssid, pass, derive('q'), derive('r'))
        }

        private fun decodeHex(value: String) = ByteArray(value.length / 2) {
            value.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }
}
