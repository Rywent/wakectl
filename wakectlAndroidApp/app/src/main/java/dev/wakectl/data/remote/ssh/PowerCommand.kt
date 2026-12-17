package dev.wakectl.data.remote.ssh

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID

internal enum class HostPower(val label: String, val verb: String) {
    POWER_OFF("Power off", "poweroff"),
    REBOOT("Reboot", "reboot"),
    SUSPEND("Suspend", "suspend"),
}

internal data class PowerResult(val exitCode: Int, val output: String)

internal class PowerCommand(action: HostPower, sshPassword: String) {
    private val password = sshPassword.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it && '\u0000' !in it }
    private val prompt = "[wakectl-sudo-${UUID.randomUUID()}]"
    private val promptBytes = prompt.encodeToByteArray()
    private val output = ByteArrayOutputStream()
    private var matched = 0

    @Volatile private var passwordRequested = false
    private var passwordSent = false

    val command: String
    init {
        val systemctl = "systemctl --no-ask-password ${action.verb}"
        val sudo = if (password == null) "sudo -n" else "sudo -S -p '$prompt'"
        command = "$systemctl || $sudo -- $systemctl"
    }

    val stdout: OutputStream = capture(stderr = false)
    val stderr: OutputStream = capture(stderr = true)

    // The prompt can span SSH packets or arrive after the diagnostic buffer fills.
    private fun capture(stderr: Boolean) = object : OutputStream() {
        override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            synchronized(output) {
                output.write(bytes, offset, minOf(length, 1024 - output.size()))
                if (stderr && password != null && !passwordRequested) {
                    for (index in offset until offset + length) {
                        val byte = bytes[index]
                        matched = when (byte) {
                            promptBytes[matched] -> matched + 1
                            promptBytes[0] -> 1
                            else -> 0
                        }
                        if (matched == promptBytes.size) {
                            passwordRequested = true
                            break
                        }
                    }
                }
            }
        }
    }

    fun respondToPasswordPrompt(stdin: () -> OutputStream) {
        val secret = password ?: return
        if (!passwordRequested || passwordSent) return

        passwordSent = true

        val bytes = secret.encodeToByteArray()

        try {
            // Closing stdin sends EOF so sudo cannot wait for a second password.
            stdin().use {
                it.write(bytes)
                it.write('\n'.code)
                it.flush()
            }
        } finally {
            bytes.fill(0)
        }
    }

    fun result(exitCode: Int): PowerResult {
        val message = synchronized(output) { output.toString(Charsets.UTF_8.name()) }.replace(prompt, "")
        val redacted = if (passwordSent && password != null) message.replace(password, "[redacted]") else message
        return PowerResult(exitCode, redacted.trim())
    }
}
