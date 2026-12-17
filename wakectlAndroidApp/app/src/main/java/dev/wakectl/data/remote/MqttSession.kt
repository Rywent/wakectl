package dev.wakectl.data.remote

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** MQTT 3.1.1 clean session for the two inbound Wakectl topics and one outbound topic. */
internal class MqttSession(private val settings: BrokerSettings) : Closeable {
    private val tcp = Socket()
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    private var tls: SSLSocket? = null
    private val root = "wakectl/${settings.device}"
    private var nextPacketId = 2
    private var pingStarted = 0L
    private var lastWrite = 0L
    private var lastRead = 0L
    private val initial = ArrayDeque<Event>()

    fun connect(subscribe: Boolean = true) {
        val port = settings.port.toInt()
        tcp.connect(InetSocketAddress(settings.host, port), 6000)
        tcp.tcpNoDelay = true

        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket(tcp, settings.host, port, true) as SSLSocket
        tls = socket
        socket.soTimeout = 6000
        socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        socket.startHandshake()

        input = DataInputStream(socket.inputStream)
        output = DataOutputStream(socket.outputStream)

        val hasPassword = settings.password.isNotEmpty()
        write(0x10) {
            field("MQTT")
            writeByte(4)
            writeByte(if (hasPassword) 0xC2 else 0x82)
            writeShort(30)
            field("wc-" + WakeProtocol.newId().take(20))
            field(settings.username)
            if (hasPassword) field(settings.password)
        }

        if (!expect(0x20).contentEquals(byteArrayOf(0, 0))) throw IOException("Broker refused authentication")
        if (!subscribe) return

        write(0x82) {
            writeShort(1)
            field("$root/status")
            writeByte(1)
            field("$root/ack")
            writeByte(1)
        }

        repeat(8) {
            val header = input.readUnsignedByte()
            val payload = readPayload(input)
            if (header == 0x90) {
                if (!payload.contentEquals(byteArrayOf(0, 1, 1, 1)))
                    throw IOException("Broker refused QoS 1 subscriptions")
                lastRead = System.nanoTime()
                return
            }
            if (header and 0xF0 != 0x30) throw IOException("Unexpected MQTT handshake packet")

            incoming(header, payload)?.let(initial::addLast)
        }

        throw IOException("Missing MQTT subscription confirmation")
    }

    fun publish(body: String) {
        val id = nextPacketId
        nextPacketId = if (id == 65535) 2 else id + 1

        write(0x32) {
            field("$root/wake")
            writeShort(id)
            write(body.toByteArray(Charsets.US_ASCII))
        }
    }

    sealed interface Event {
        data class Presence(val body: String, val retained: Boolean) : Event
        data class Reply(val body: String) : Event
    }

    fun poll(): Event? {
        initial.removeFirstOrNull()?.let { return it }
        val now = System.nanoTime()
        if (pingStarted != 0L && now - pingStarted >= 5_000_000_000L)
            throw SocketTimeoutException("MQTT keepalive expired")

        if (pingStarted == 0L &&
            (now - lastRead >= 10_000_000_000L || now - lastWrite >= 15_000_000_000L)) {
            write(0xC0) {}
            pingStarted = now
        }

        val socket = checkNotNull(tls)
        socket.soTimeout = 250
        val header = try {
            input.readUnsignedByte()
        } catch (_: SocketTimeoutException) {
            return null
        }
        // Once the header is consumed, a partial payload is fatal to the stream framing.
        socket.soTimeout = 4000
        val payload = readPayload(input)
        lastRead = System.nanoTime()

        return when {
            header == 0xD0 && payload.isEmpty() -> {
                pingStarted = 0
                null
            }
            // PUBACK only confirms receipt by the broker. The controller responds on the ack topic.
            header == 0x40 && payload.size == 2 -> null
            header and 0xF0 == 0x30 -> incoming(header, payload)
            else -> throw IOException("Unexpected MQTT packet")
        }
    }

    private fun incoming(header: Int, bytes: ByteArray): Event? {
        val qos = (header shr 1) and 3
        if (qos !in 0..1) throw IOException("Unexpected MQTT delivery level")

        val packet = DataInputStream(bytes.inputStream())
        val length = packet.readUnsignedShort()
        if (length == 0 || length > packet.available() - (if (qos == 1) 2 else 0))
            throw IOException("Invalid MQTT topic length")

        val topic = ByteArray(length).also { packet.readFully(it) }.toString(Charsets.UTF_8)

        if (qos == 1) {
            val id = packet.readUnsignedShort()
            if (id == 0) throw IOException("Invalid MQTT packet ID")

            write(0x40) { writeShort(id) }
        }

        if (packet.available() > 144) return null

        val payload = packet.readBytes().toString(Charsets.US_ASCII)

        return when {
            topic == "$root/status" -> Event.Presence(payload, retained = header and 1 != 0)
            topic == "$root/ack" && header and 1 == 0 -> Event.Reply(payload)
            else -> null
        }
    }

    private fun expect(header: Int): ByteArray {
        if (input.readUnsignedByte() != header) throw IOException("Unexpected MQTT handshake packet")
        return readPayload(input)
    }

    private fun write(header: Int, body: DataOutputStream.() -> Unit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).body()
        output.writeByte(header)
        var remaining = bytes.size()

        do {
            val digit = remaining % 128
            remaining /= 128
            output.writeByte(if (remaining > 0) digit or 128 else digit)
        } while (remaining > 0)

        bytes.writeTo(output)
        output.flush()
        lastWrite = System.nanoTime()
    }

    private fun DataOutputStream.field(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeShort(bytes.size)
        write(bytes)
    }

    override fun close() {
        try {
            tls?.close()
        } finally {
            tcp.close()
        }
    }

    internal companion object {
        fun readPayload(input: DataInputStream): ByteArray {
            var length = 0
            var factor = 1
            repeat(4) {
                val digit = input.readUnsignedByte()
                length += (digit and 127) * factor
                if (length > 4096) throw IOException("MQTT frame exceeds limit")
                if (digit < 128) return ByteArray(length).also { input.readFully(it) }

                factor *= 128
            }

            throw IOException("Invalid MQTT frame length")
        }
    }
}
