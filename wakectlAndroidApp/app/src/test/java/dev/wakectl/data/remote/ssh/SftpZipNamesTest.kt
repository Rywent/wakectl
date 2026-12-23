package dev.wakectl.data.remote.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SftpZipNamesTest {
    @Test
    fun usesTheFolderNameForTheArchive() {
        assertEquals("Мои файлы", sftpZipFolderName("/home/user/Мои файлы/"))
        assertEquals("photos.2026", sftpZipFolderName("/home/user/photos.2026"))
        assertEquals("SFTP", sftpZipFolderName("/"))
    }

    @Test
    fun rejectsNamesThatCanBecomePathsWhenUnzipped() {
        listOf("", ".", "..", ".. ", "nested/file", "..\\file", "C:drive", "bad\u0000name").forEach {
            assertFalse(it, isZipPathSegment(it))
        }
        assertTrue(isZipPathSegment(".hidden"))
        assertTrue(isZipPathSegment("report 2026.txt"))
    }
}
