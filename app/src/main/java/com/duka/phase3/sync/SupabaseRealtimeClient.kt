package com.duka.phase3.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Supabase Realtime (Phoenix WebSocket) invalidation stream.
 * Invokes [onTick] on matching postgres_changes events (debounced) plus a bounded
 * fallback poll interval so offline/reconnects converge automatically.
 */
class SupabaseRealtimeClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun observeTableTicks(
        scope: CoroutineScope,
        table: String,
        filter: String? = null,
        pollFallbackMillis: Long = 8_000L,
        onTick: suspend () -> Unit
    ): Job {
        return scope.launch(Dispatchers.IO) {
            val tickChannel = Channel<Unit>(capacity = Channel.CONFLATED)
            var wsJob: Job? = null

            if (SupabaseConfig.IS_CONFIGURED) {
                wsJob = launch {
                    var backoffMs = 2_000L
                    while (isActive) {
                        val closed = CompletableDeferred<Boolean>()
                        val request = Request.Builder().url(SupabaseConfig.realtimeUrl).build()
                        val socket = httpClient.newWebSocket(request, object : WebSocketListener() {
                            private val refCounter = AtomicLong(1)

                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                val configObj = buildJsonObject {
                                    put("event", "*")
                                    put("schema", "public")
                                    put("table", table)
                                    if (filter != null) put("filter", filter)
                                }
                                val joinPayload = buildJsonObject {
                                    put("config", buildJsonObject {
                                        put("broadcast", buildJsonObject { put("ack", false); put("self", false) })
                                        put("presence", buildJsonObject { put("key", "") })
                                        put("postgres_changes", buildJsonArray { add(configObj) })
                                    })
                                }
                                val msg = buildJsonObject {
                                    put("topic", "realtime:public:$table")
                                    put("event", "phx_join")
                                    put("payload", joinPayload)
                                    put("ref", refCounter.getAndIncrement().toString())
                                }
                                webSocket.send(msg.toString())
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                try {
                                    val obj = json.parseToJsonElement(text) as? JsonObject ?: return
                                    val event = (obj["event"] as? JsonPrimitive)?.content
                                    if (event == "postgres_changes") {
                                        tickChannel.trySend(Unit)
                                    }
                                } catch (_: Exception) {
                                }
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                                if (!closed.isCompleted) closed.complete(true)
                            }

                            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                                if (!closed.isCompleted) closed.complete(true)
                            }

                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                if (!closed.isCompleted) closed.complete(true)
                            }
                        })
                        val heartbeatJob = launch {
                            val refs = AtomicLong(1000)
                            while (isActive && !closed.isCompleted) {
                                delay(25_000)
                                val hb = buildJsonObject {
                                    put("topic", "phoenix")
                                    put("event", "heartbeat")
                                    put("payload", buildJsonObject { })
                                    put("ref", refs.getAndIncrement().toString())
                                }
                                socket.send(hb.toString())
                            }
                        }
                        closed.await()
                        heartbeatJob.cancel()
                        socket.close(1000, null)
                        if (!isActive) break
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                    }
                }
            }

            try {
                while (isActive) {
                    withTimeoutOrNull(pollFallbackMillis) {
                        tickChannel.receive()
                        true
                    }
                    if (!isActive) break
                    delay(300) // debounce burst of events
                    while (tickChannel.tryReceive().isSuccess) { }
                    try {
                        onTick()
                    } catch (_: Exception) {
                    }
                }
            } finally {
                wsJob?.cancel()
                tickChannel.close()
            }
        }
    }
}
