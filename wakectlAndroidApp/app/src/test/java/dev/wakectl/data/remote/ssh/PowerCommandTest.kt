package dev.wakectl.data.remote.ssh

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class PowerCommandTest {
    @Test fun respondsOnceToTheSudoStderrPrompt() {
        val secret = "demo value ' & \\$"
        val command = PowerCommand(HostPower.SUSPEND, secret)
        val stdin = ByteArrayOutputStream()
        val prompt = command.command.substringAfter("-p '").substringBefore("'").encodeToByteArray()
        val midpoint = prompt.size / 2

        assertFalse(command.command.contains(secret))
        command.stdout.write(prompt)
        command.respondToPasswordPrompt { stdin }
        command.stderr.write(prompt, 0, midpoint)
        command.respondToPasswordPrompt { stdin }

        assertEquals(0, stdin.size())

        command.stderr.write(prompt, midpoint, prompt.size - midpoint)
        command.respondToPasswordPrompt { stdin }
        command.stderr.write(prompt)
        command.respondToPasswordPrompt { stdin }

        assertArrayEquals((secret + "\n").encodeToByteArray(), stdin.toByteArray())

        command.stderr.write("sudo: rejected $secret".encodeToByteArray())
        val result = command.result(1)

        assertFalse(result.output.contains(prompt.decodeToString()))
        assertFalse(result.output.contains(secret))
        assertTrue(result.output.contains("sudo: rejected [redacted]"))
    }

    @Test fun sendsNoPasswordForDirectOrPasswordlessSuccess() {
        val command = PowerCommand(HostPower.POWER_OFF, "sample-password")
        command.respondToPasswordPrompt { error("Opened stdin without a sudo password prompt") }

        assertEquals(0, command.result(0).exitCode)
    }

    @Test fun keepsNonInteractiveSudoAvailableWithoutAnSshPassword() {
        val command = PowerCommand(HostPower.REBOOT, "")

        assertEquals("systemctl --no-ask-password reboot || sudo -n -- systemctl --no-ask-password reboot", command.command)
        command.respondToPasswordPrompt { error("Opened stdin without an SSH password") }
    }
}
