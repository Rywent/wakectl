package dev.wakectl.data.repository

import dev.wakectl.data.remote.BrokerSettings
import dev.wakectl.data.remote.MqttSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.net.ssl.SSLException

class WakeRepository @Inject constructor() {
    suspend fun testBroker(settings: BrokerSettings) = withContext(Dispatchers.IO) {
        MqttSession(settings).use { it.connect(subscribe = false) }
    }

    sealed interface Update {
        data object Connected : Update
        data class Presence(val value: String, val retained: Boolean) : Update
        data class Reply(val value: String) : Update
    }

    suspend fun connect(settings: BrokerSettings, outgoing: () -> String?, update: suspend (Update) -> Unit) =
        withContext(Dispatchers.IO) {
            MqttSession(settings).use { session ->
                session.connect()

                update(Update.Connected)

                while (true) {
                    currentCoroutineContext().ensureActive()

                    outgoing()?.let(session::publish)

                    when (val message = session.poll()) {
                        is MqttSession.Event.Presence -> update(Update.Presence(message.body, message.retained))
                        is MqttSession.Event.Reply -> update(Update.Reply(message.body))
                        null -> Unit
                    }
                }
            }
        }

    fun describe(e: Exception): String = when {
        e is SSLException -> "TLS validation or handshake failed"
        e is UnknownHostException -> "Broker hostname could not be resolved"
        e is SocketTimeoutException && e.message == "MQTT keepalive expired" -> "MQTT PINGRESP timed out"
        e is SocketTimeoutException -> "Broker did not respond in time"
        e.message == "Broker refused authentication" -> "Broker refused authentication"
        e.message == "Broker refused QoS 1 subscriptions" -> "Broker refused QoS 1 subscriptions"
        else -> "MQTT connection interrupted"
    }
}
