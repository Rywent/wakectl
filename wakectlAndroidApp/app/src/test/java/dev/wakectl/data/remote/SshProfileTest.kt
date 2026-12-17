package dev.wakectl.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SshProfileTest {
    @Test fun buildsAddressesForBothClients() {
        val profile = SshProfile("  arch.example.org ", " arch ", " 2222 ")

        assertEquals("ssh://arch@arch.example.org:2222", profile.address("ssh"))
        assertEquals("sftp://arch@arch.example.org:2222", profile.address("sftp"))
        assertEquals("ssh://arch@[fd00::10]:22", SshProfile("[fd00::10]", "arch").address("ssh"))
        assertEquals("sftp://arch%40home@100.80.12.3:22", SshProfile("100.80.12.3", "arch@home").address("sftp"))
    }

    @Test fun rejectsEmbeddedUrlsPathsCredentialsAndInvalidPorts() {
        for (host in listOf("ssh://arch.example.org", "arch.example.org/files",
            "host?target=other", "host#fragment", "other@host", "host:22", "")) {
            assertNull(host, SshProfile(host, "arch").address("ssh"))
        }

        assertNull(SshProfile("arch", "user:secret").address("ssh"))
        assertNull(SshProfile("arch", "").address("ssh"))
        assertNull(SshProfile("arch", "arch", "0").address("sftp"))
        assertNull(SshProfile("arch", "arch", "65536").address("sftp"))
    }
}
