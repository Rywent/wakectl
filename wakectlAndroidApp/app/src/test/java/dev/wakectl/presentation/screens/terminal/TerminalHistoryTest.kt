package dev.wakectl.presentation.screens.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalHistoryTest {
    @Test fun exportPreservesUtf8AcrossChunksAndRemovesTerminalControls() {
        val history = TerminalHistory()
        val bytes = "a\u001b[31mЖ\u001b[0m\u001b]0;title\u0007\r\nnext".toByteArray()
        val split = bytes.indexOf(0xd0.toByte()) + 1
        history.append(bytes, split)
        history.append(bytes.copyOfRange(split, bytes.size), bytes.size - split)

        assertEquals("aЖ\nnext", history.text())
    }

    @Test fun historyDropsOldChunksWhenItsLimitShrinks() {
        val history = TerminalHistory()
        val old = "old\n".repeat(12_000).toByteArray()
        val recent = "recent\n".repeat(5_000).toByteArray()
        history.append(old, old.size)
        history.append(recent, recent.size)
        history.setLimit(64)
        val text = history.text()

        assertFalse(text.contains("old"))
        assertTrue(text.endsWith("recent\n"))
    }
}
