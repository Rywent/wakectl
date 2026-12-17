package dev.wakectl.presentation.screens.terminal

internal class TerminalHistory {
    private val chunks = ArrayDeque<ByteArray>()
    private var size = 0
    private var limit = 512 * 1024

    @Synchronized fun setLimit(kib: Int) {
        limit = kib * 1024
        trim()
    }

    @Synchronized fun append(bytes: ByteArray, count: Int) {
        chunks.addLast(bytes.copyOf(count))
        size += count
        trim()
    }

    @Synchronized private fun trim() {
        while (size > limit) size -= chunks.removeFirst().size
    }

    fun text(): String {
        val bytes = synchronized(this) {
            ByteArray(size).also { result ->
                var offset = 0
                for (chunk in chunks) {
                    chunk.copyInto(result, offset)
                    offset += chunk.size
                }
            }
        }

        return bytes.decodeToString().replace(terminalControls, "").replace("\r\n", "\n")
            .replace('\r', '\n').filter { it == '\n' || it == '\t' || !it.isISOControl() }
    }

    private companion object {
        val terminalControls = Regex(
            "\u001b(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007\\u001b]*(?:\u0007|\u001b\\\\|$)" +
                "|[P^_X][^\\u001b]*(?:\u001b\\\\|$)|[ -/]*[0-~])"
        )
    }
}
