package com.atharok.btremote.data.firetv

import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_DIAL_PORT
import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_VOICE_PORT
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

interface FireTvPcmSource {
    suspend fun streamPcm(onChunk: suspend (ByteArray) -> Unit)
}

class FireTvClient(
    private val httpClient: OkHttpClient = createDefaultFireTvHttpClient(),
    private val useTls: Boolean = true,
    private val dialPort: Int = DEFAULT_FIRE_TV_DIAL_PORT,
    private val voicePort: Int = DEFAULT_FIRE_TV_VOICE_PORT
) {
    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val TEXT_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
        private const val DIAL_REMOTE_APP = "FireTVRemote"
        private const val WAKE_UP_SETTLE_MS = 200L
        private const val WAKE_UP_STATUS_ATTEMPTS = 10
        const val SAMPLE_RATE_HZ = 16_000
        const val BYTES_PER_SECOND = SAMPLE_RATE_HZ * 2
        const val CHUNK_BYTES = BYTES_PER_SECOND / 10 // 100 ms = 3200 bytes
        private const val TRAILING_SILENCE_CHUNKS = 5 // 500 ms

        fun createDefaultFireTvHttpClient(): OkHttpClient {
            // Fire TV uses a self-signed certificate on LAN ports 8080 and 9090.
            // Scope this TrustManager strictly to this dedicated Fire TV client.
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            }
            return OkHttpClient.Builder()
                .sslSocketFactory(sslContext.socketFactory, trustManager)
                .hostnameVerifier { _, _ -> true }
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .build()
        }
    }

    private fun httpScheme(): String = if (useTls) "https" else "http"
    private fun wsScheme(): String = if (useTls) "wss" else "ws"

    private fun formatHost(host: String): String {
        val trimmed = host.trim()
        return if (":" in trimmed && !trimmed.startsWith("[")) "[$trimmed]" else trimmed
    }

    private fun baseUrl(host: String, port: Int): String = "${httpScheme()}://${formatHost(host)}:$port"
    private fun voiceUrl(host: String): String = "${wsScheme()}://${formatHost(host)}:$voicePort/"
    private fun dialUrl(host: String): String = "http://${formatHost(host)}:$dialPort/apps/$DIAL_REMOTE_APP"

    suspend fun wakeUp(
        host: String,
        port: Int,
        apiKey: String,
        clientToken: String = "",
        pollAttempts: Int = WAKE_UP_STATUS_ATTEMPTS,
        settleMs: Long = WAKE_UP_SETTLE_MS
    ) {
        withContext(Dispatchers.IO) {
            val wakeClient = httpClient.newBuilder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .build()
            val dialRequest = Request.Builder()
                .url(dialUrl(host))
                .post("".toRequestBody(TEXT_MEDIA_TYPE))
                .build()
            wakeClient.newCall(dialRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("DIAL wake-up failed with HTTP ${response.code}")
                }
            }
            val statusRequest = Request.Builder()
                .url("${baseUrl(host, port)}/v1/FireTV/status")
                .addHeader("x-api-key", apiKey)
                .apply {
                    if (clientToken.isNotBlank()) addHeader("x-client-token", clientToken)
                }
                .get()
                .build()
            var lastError: IOException? = null
            repeat(pollAttempts.coerceAtLeast(1)) {
                if (settleMs > 0L) delay(settleMs)
                try {
                    httpClient.newCall(statusRequest).execute().use { response ->
                        if (response.isSuccessful || response.code == 401 || response.code == 403) {
                            return@withContext
                        }
                        lastError = IOException("Fire TV status check failed with HTTP ${response.code}")
                    }
                } catch (e: IOException) {
                    lastError = e
                }
            }
            throw lastError ?: IOException("Fire TV did not respond after wake-up")
        }
    }

    suspend fun showAuthenticationChallenge(
        host: String,
        port: Int,
        apiKey: String,
        friendlyName: String
    ) {
        val body = buildJsonObject {
            put("friendlyName", friendlyName)
        }.toString()

        executeWithWakeRetry(host, port, apiKey) {
            postJson(
                url = "${baseUrl(host, port)}/v1/FireTV/pin/display",
                apiKey = apiKey,
                clientToken = "",
                jsonBody = body
            )
        }
    }

    suspend fun verifyPin(
        host: String,
        port: Int,
        apiKey: String,
        pin: String
    ): String {
        val body = buildJsonObject {
            put("pin", pin.trim())
        }.toString()

        val responseText = postJson(
            url = "${baseUrl(host, port)}/v1/FireTV/pin/verify",
            apiKey = apiKey,
            clientToken = "",
            jsonBody = body
        )
        val json = Json.parseToJsonElement(responseText).jsonObject
        val token = json["description"]?.jsonPrimitive?.content.orEmpty()
        if (token.isBlank()) {
            throw IOException("Missing client token in PIN verification response")
        }
        return token
    }

    suspend fun verifyToken(
        host: String,
        port: Int,
        apiKey: String,
        clientToken: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (clientToken.isBlank()) return@withContext false
        val statusRequest = Request.Builder()
            .url("${baseUrl(host, port)}/v1/FireTV/status")
            .addHeader("x-api-key", apiKey)
            .addHeader("x-client-token", clientToken)
            .get()
            .build()
        fun probeOnce(): Boolean? {
            return httpClient.newCall(statusRequest).execute().use { response ->
                when {
                    response.isSuccessful -> true
                    response.code == 401 || response.code == 403 -> false
                    else -> null
                }
            }
        }
        try {
            probeOnce() ?: false
        } catch (_: IOException) {
            try {
                wakeUp(host, port, apiKey, clientToken, pollAttempts = 4, settleMs = WAKE_UP_SETTLE_MS)
                probeOnce() ?: false
            } catch (_: IOException) {
                false
            }
        }
    }

    suspend fun voiceCommand(
        host: String,
        port: Int,
        apiKey: String,
        clientToken: String,
        action: String
    ) {
        require(action == "start" || action == "stop") { "action must be 'start' or 'stop'" }
        postJson(
            url = "${baseUrl(host, port)}/v1/FireTV/voiceCommand?action=$action",
            apiKey = apiKey,
            clientToken = clientToken,
            jsonBody = null
        )
    }

    suspend fun streamVoiceSession(
        config: FireTvDeviceConfig,
        pcmSource: FireTvPcmSource,
        silenceChunkDelayMs: Long = 100L,
        onListeningStarted: () -> Unit = {},
        onFinishing: () -> Unit = {}
    ) {
        require(config.isPaired) { "Fire TV is not paired over Wi-Fi" }

        executeWithWakeRetry(config.host, config.port, config.apiKey, config.clientToken) {
            voiceCommand(
                host = config.host,
                port = config.port,
                apiKey = config.apiKey,
                clientToken = config.clientToken,
                action = "start"
            )
        }

        var webSocket: WebSocket? = null
        try {
            webSocket = openVoiceWebSocket(config.host)
            onListeningStarted()

            pcmSource.streamPcm { chunk ->
                if (chunk.isNotEmpty()) {
                    val sent = webSocket.send(chunk.toByteString())
                    if (!sent) throw IOException("Voice WebSocket closed while streaming")
                }
            }
        } finally {
            withContext(NonCancellable) {
                onFinishing()
                webSocket?.let { ws ->
                    runCatching {
                        val silence = ByteArray(CHUNK_BYTES).toByteString()
                        repeat(TRAILING_SILENCE_CHUNKS) {
                            if (silenceChunkDelayMs > 0L) delay(silenceChunkDelayMs)
                            ws.send(silence)
                        }
                    }
                    runCatching { ws.close(1000, "End of utterance") }
                }
                runCatching {
                    voiceCommand(
                        host = config.host,
                        port = config.port,
                        apiKey = config.apiKey,
                        clientToken = config.clientToken,
                        action = "stop"
                    )
                }
            }
        }
    }

    private suspend fun openVoiceWebSocket(host: String): WebSocket {
        val opened = CompletableDeferred<WebSocket>()
        val request = Request.Builder()
            .url(voiceUrl(host))
            .build()

        val wsClient = httpClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
        val ws = wsClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(webSocket)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!opened.isCompleted) {
                    opened.completeExceptionally(
                        IOException("Voice WebSocket failed: ${t.message ?: response?.code}", t)
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!opened.isCompleted) {
                    opened.completeExceptionally(IOException("Voice WebSocket closed ($code): $reason"))
                }
            }
        })

        return try {
            opened.await()
        } catch (t: Throwable) {
            ws.cancel()
            throw t
        }
    }

    private suspend fun <T> executeWithWakeRetry(
        host: String,
        port: Int,
        apiKey: String,
        clientToken: String = "",
        block: suspend () -> T
    ): T {
        return try {
            block()
        } catch (firstError: IOException) {
            try {
                wakeUp(host, port, apiKey, clientToken)
            } catch (wakeError: Throwable) {
                throw IOException(
                    "${firstError.message ?: "Connection failed"} (wake-up failed: ${wakeError.message})",
                    firstError
                )
            }
            block()
        }
    }

    private suspend fun postJson(
        url: String,
        apiKey: String,
        clientToken: String,
        jsonBody: String?
    ): String = withContext(Dispatchers.IO) {
        val body = if (jsonBody != null) jsonBody.toRequestBody(JSON_MEDIA_TYPE) else ByteArray(0).toRequestBody(null)
        val request = Request.Builder()
            .url(url)
            .addHeader("x-api-key", apiKey)
            .apply {
                if (clientToken.isNotBlank()) addHeader("x-client-token", clientToken)
            }
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${responseBody.ifBlank { response.message }}")
            }
            responseBody
        }
    }
}
