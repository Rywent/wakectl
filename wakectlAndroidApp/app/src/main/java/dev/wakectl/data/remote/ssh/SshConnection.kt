package dev.wakectl.data.remote.ssh

import android.os.SystemClock
import android.util.Base64
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import dev.wakectl.data.remote.SshProfile
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal class SshSecret(val password: String = "", val privateKey: ByteArray? = null, val passphrase: String = "")
internal class SshHostKey(val presented: String, val expected: String?) : IOException()
internal class SshAuthentication(message: String, cause: Throwable) : IOException(message, cause)
internal data class PtySize(val rows: Int, val columns: Int, val width: Int, val height: Int)
internal data class RemoteFile(val name: String, val directory: Boolean, val size: Long)
internal data class RemotePath(val path: String, val directory: Boolean)
internal class SshConnection(
    private val profile: SshProfile,
    private val fingerprint: String?,
    private val keepalive: Int,
) {
    private val closed = AtomicBoolean()
    private val client = JSch()
    private val session = client.getSession(profile.username, profile.host, profile.port.toInt())
    @Volatile private var socket: Socket? = null
    @Volatile private var shell: ChannelShell? = null
    @Volatile private var outputStream: OutputStream? = null
    @Volatile private var rejected: SshHostKey? = null
    @Volatile var address: String? = null
        private set
    @Volatile var connectMillis: Long? = null
        private set

    fun connect(secret: SshSecret, authenticating: () -> Unit) {
        client.setHostKeyRepository(object : HostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                val digest = MessageDigest.getInstance("SHA-256").digest(key)
                val offered = "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP or Base64.NO_PADDING)
                if (offered == fingerprint) {
                    authenticating()
                    return HostKeyRepository.OK
                }

                rejected = SshHostKey(offered, fingerprint)

                return if (fingerprint == null) HostKeyRepository.NOT_INCLUDED else HostKeyRepository.CHANGED
            }

            override fun add(hostkey: HostKey?, userinfo: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID() = "Wakectl pinned host key"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        })

        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig("PreferredAuthentications", if (secret.privateKey == null) "password" else "publickey")
        session.setSocketFactory(object : SocketFactory {
            override fun createSocket(host: String, port: Int): Socket {
                val candidate = Socket()
                socket = candidate

                try {
                    checkOpen()

                    val target = InetSocketAddress(host, port)
                    val started = SystemClock.elapsedRealtime()
                    candidate.connect(target, 12_000)
                    connectMillis = SystemClock.elapsedRealtime() - started
                    address = candidate.inetAddress.hostAddress

                    return candidate
                } catch (e: Exception) {
                    candidate.close()
                    throw e
                }
            }

            override fun getInputStream(socket: Socket) = socket.getInputStream()
            override fun getOutputStream(socket: Socket) = socket.getOutputStream()
        })
        val password = secret.password.toByteArray()
        val passphrase = secret.passphrase.takeIf(String::isNotEmpty)?.toByteArray()
        val key = secret.privateKey?.copyOf()

        try {
            if (key == null) session.setPassword(password)
            else try {
                client.addIdentity("Wakectl", key, null, passphrase)
            } catch (e: JSchException) {
                throw SshAuthentication("Private key or passphrase could not be read.", e)
            }

            session.setServerAliveInterval(keepalive * 1000)
            session.setServerAliveCountMax(3)

            checkOpen()

            session.connect(12_000)

            checkOpen()
        } catch (e: JSchException) {
            rejected?.let { throw it }
            if (e.message.orEmpty().startsWith("Auth fail", ignoreCase = true) ||
                e.message.orEmpty().startsWith("Auth cancel", ignoreCase = true)) throw SshAuthentication("The SSH server rejected these credentials.", e)

            throw e
        } finally {
            password.fill(0)
            passphrase?.fill(0)
            key?.fill(0)
            runCatching { client.removeAllIdentity() }
        }
    }

    fun runShell(size: PtySize, started: () -> Unit, output: (ByteArray, Int) -> Unit): Int {
        checkOpen()

        val channel = session.openChannel("shell") as ChannelShell
        shell = channel

        try {
            channel.setPty(true)
            channel.setPtyType("xterm-256color", size.columns, size.rows, size.width, size.height)
            channel.setEnv("LC_CTYPE", "C.UTF-8")
            val input = channel.inputStream
            outputStream = channel.outputStream
            channel.connect(10_000)

            checkOpen()

            started()

            val buffer = ByteArray(16 * 1024)

            while (!closed.get()) {
                val count = input.read(buffer)
                if (count < 0) break

                output(buffer, count)
            }

            return channel.exitStatus
        } finally {
            channel.disconnect()
            shell = null
            outputStream = null
        }
    }

    fun send(bytes: ByteArray) {
        checkOpen()

        val output = outputStream ?: throw IOException("SSH shell is closed")
        output.write(bytes)
        output.flush()
    }

    fun resize(size: PtySize) {
        shell?.setPtySize(size.columns, size.rows, size.width, size.height)
    }

    fun power(action: HostPower, password: String): PowerResult {
        checkOpen()

        val command = PowerCommand(action, password)
        val channel = session.openChannel("exec") as ChannelExec

        try {
            channel.setCommand(command.command)
            channel.setOutputStream(command.stdout)
            channel.setErrStream(command.stderr)
            channel.connect(8_000)
            val deadline = SystemClock.elapsedRealtime() + 10_000

            while (!channel.isClosed && SystemClock.elapsedRealtime() < deadline) {
                command.respondToPasswordPrompt { channel.outputStream }
                Thread.sleep(100)
            }

            return command.result(channel.exitStatus)
        } finally {
            channel.disconnect()
        }
    }

    fun localIpv4(mac: String, configured: String): String? {
        return try {
            checkOpen()

            val channel = session.openChannel("exec") as ChannelExec

            try {
                val output = ByteArrayOutputStream()
                val limit = 32 * 1024
                val capture = object : OutputStream() {
                    override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)

                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        synchronized(output) {
                            output.write(bytes, offset, minOf(length, limit - output.size()))
                        }
                    }
                }

                channel.setCommand(sshLanCommand)
                channel.setOutputStream(capture)
                channel.connect(3_000)
                val deadline = SystemClock.elapsedRealtime() + 3_000

                while (!channel.isClosed && SystemClock.elapsedRealtime() < deadline) Thread.sleep(25)

                if (!channel.isClosed || channel.exitStatus != 0 || output.size() >= limit) return null

                selectSshLanAddress(output.toString(Charsets.UTF_8.name()), mac, configured, address)
            } finally {
                channel.disconnect()
            }
        } catch (_: IOException) {
            null
        } catch (_: JSchException) {
            null
        }
    }

    fun inspectPath(path: String): RemotePath = useSftp { sftp ->

        val resolved = sftp.realpath(path)
        val attributes = sftp.stat(literalPath(resolved))
        if (!attributes.isDir && !attributes.isReg) throw IOException("The path is neither a directory nor a regular file.")

        RemotePath(resolved, attributes.isDir)
    }

    fun files(path: String): Pair<String, List<RemoteFile>> = useSftp { sftp ->
        val directory = sftp.realpath(path)
        val items = mutableListOf<RemoteFile>()
        sftp.ls(literalPath(directory)) { entry ->
            if (entry.filename != "." && entry.filename != ".." && '/' !in entry.filename) {
                items += RemoteFile(entry.filename, entry.attrs.isDir, entry.attrs.size)
            }

            if (items.size >= 3000) ChannelSftp.LsEntrySelector.BREAK else ChannelSftp.LsEntrySelector.CONTINUE
        }
        directory to items.sortedWith(compareBy<RemoteFile> { !it.directory }.thenBy { it.name.lowercase() })
    }

    fun download(path: String, output: OutputStream) = useSftp { sftp ->
        sftp.get(literalPath(path), output)
    }

    fun downloadFolder(
        path: String,
        archive: ZipOutputStream,
        checkActive: () -> Unit,
        onFileArchived: () -> Unit,
    ): Int = useSftp { sftp ->
        val pending = ArrayDeque<Pair<String, String>>()
        pending.addLast(path to "${sftpZipFolderName(path)}/")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var skipped = 0

        while (pending.isNotEmpty()) {
            checkActive()
            val (remote, folderEntry) = pending.removeLast()
            if (!sftp.lstat(literalPath(remote)).isDir) throw IOException("The remote folder is no longer available.")

            archive.putNextEntry(ZipEntry(folderEntry))
            archive.closeEntry()
            val entries = mutableListOf<String>()
            sftp.ls(literalPath(remote)) { entry ->
                checkActive()
                val name = entry.filename

                if (name != "." && name != "..") {
                    if (isZipPathSegment(name)) entries += name
                    else skipped++
                }

                ChannelSftp.LsEntrySelector.CONTINUE
            }

            for (name in entries) {
                checkActive()
                val child = remote.trimEnd('/') + "/" + name
                val attributes = sftp.lstat(literalPath(child))

                when {
                    attributes.isDir -> pending.addLast(child to "$folderEntry$name/")
                    attributes.isReg && !attributes.isLink -> {
                        archive.putNextEntry(ZipEntry(folderEntry + name))
                        sftp.get(literalPath(child)).use { input ->
                            while (true) {
                                checkActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                archive.write(buffer, 0, count)
                            }
                        }
                        archive.closeEntry()
                        onFileArchived()
                    }
                    else -> skipped++
                }
            }
        }

        skipped
    }

    private fun literalPath(path: String): String = buildString {
        for (char in path) {
            if (char == '*' || char == '?' || char == '\\') append('\\')
            append(char)
        }
    }

    private fun openSftp(): ChannelSftp {
        checkOpen()

        val channel = session.openChannel("sftp") as ChannelSftp

        try {
            channel.connect(10_000)

            checkOpen()
            return channel
        } catch (e: Exception) {
            channel.disconnect()
            throw e
        }
    }

    private fun <T> useSftp(block: (ChannelSftp) -> T): T {
        val channel = openSftp()
        return try {
            block(channel)
        } finally {
            channel.disconnect()
        }
    }

    private fun checkOpen() {
        if (closed.get()) throw IOException("SSH connection closed")
    }

    fun close() {
        if (closed.compareAndSet(false, true)) runCatching { socket?.close() }
    }

    fun dispose() {
        close()
        session.disconnect()
    }

    companion object {
        fun generateKey(): Pair<ByteArray, String> {
            val pair = KeyPair.genKeyPair(JSch(), KeyPair.ECDSA, 256)
            try {
                val private = ByteArrayOutputStream().also { pair.writePrivateKey(it) }.toByteArray()
                val public = ByteArrayOutputStream().also { pair.writePublicKey(it, "wakectl") }.toString("UTF-8")
                return private to public.trim()
            } finally {
                pair.dispose()
            }
        }
    }
}
