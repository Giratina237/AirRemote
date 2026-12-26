package com.atharok.btremote.data.firetv

import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_API_KEY
import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_PORT
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import com.atharok.btremote.domain.entities.firetv.decodeFireTvConfigs
import com.atharok.btremote.domain.entities.firetv.encodeFireTvConfigs
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FireTvClientTest {

    @Test
    fun pairing_requestsAndVerifiesPin() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"description":"tok_secret_123"}"""))
        server.start()
        try {
            val client = FireTvClient(httpClient = OkHttpClient(), useTls = false)

            client.showAuthenticationChallenge(
                host = server.hostName,
                port = server.port,
                apiKey = "0987654321",
                friendlyName = "AirRemote"
            )
            val pinReq = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("POST", pinReq.method)
            assertEquals("/v1/FireTV/pin/display", pinReq.path)
            assertEquals("0987654321", pinReq.getHeader("x-api-key"))
            assertTrue(pinReq.body.readUtf8().contains("\"friendlyName\":\"AirRemote\""))

            val token = client.verifyPin(
                host = server.hostName,
                port = server.port,
                apiKey = "0987654321",
                pin = " 4321 "
            )
            assertEquals("tok_secret_123", token)
            val verifyReq = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("POST", verifyReq.method)
            assertEquals("/v1/FireTV/pin/verify", verifyReq.path)
            assertTrue(verifyReq.body.readUtf8().contains("\"pin\":\"4321\""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun streamVoiceSession_sendsStartWebSocketPcmSilenceAndStop() = runBlocking {
        val restServer = MockWebServer()
        restServer.enqueue(MockResponse().setResponseCode(200).setBody("{}")) // start
        restServer.enqueue(MockResponse().setResponseCode(200).setBody("{}")) // stop
        restServer.start()

        val wsServer = MockWebServer()
        val receivedFrames = CopyOnWriteArrayList<ByteString>()
        val closedLatch = CountDownLatch(1)
        wsServer.enqueue(
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    receivedFrames.add(bytes)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    closedLatch.countDown()
                }
            })
        )
        wsServer.start()

        try {
            val client = FireTvClient(
                httpClient = OkHttpClient(),
                useTls = false,
                voicePort = wsServer.port
            )
            val config = FireTvDeviceConfig(
                host = restServer.hostName,
                port = restServer.port,
                clientToken = "tok_123",
                apiKey = "0987654321"
            )
            val sampleChunk = ByteArray(1600) { 0x2A }
            var started = false
            var finishing = false

            client.streamVoiceSession(
                config = config,
                pcmSource = object : FireTvPcmSource {
                    override suspend fun streamPcm(onChunk: suspend (ByteArray) -> Unit) {
                        onChunk(sampleChunk)
                    }
                },
                silenceChunkDelayMs = 0L,
                onListeningStarted = { started = true },
                onFinishing = { finishing = true }
            )

            assertTrue(started)
            assertTrue(finishing)
            assertTrue(closedLatch.await(3, TimeUnit.SECONDS))

            val startReq = restServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/FireTV/voiceCommand?action=start", startReq.path)
            assertEquals("tok_123", startReq.getHeader("x-client-token"))

            val stopReq = restServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("/v1/FireTV/voiceCommand?action=stop", stopReq.path)
            assertEquals("tok_123", stopReq.getHeader("x-client-token"))

            // 1 audio chunk + 5 trailing silence chunks of 3200 bytes
            assertEquals(6, receivedFrames.size)
            assertEquals(1600, receivedFrames[0].size)
            for (i in 1..5) {
                assertEquals(FireTvClient.CHUNK_BYTES, receivedFrames[i].size)
            }
        } finally {
            restServer.shutdown()
            wsServer.shutdown()
        }
    }

    @Test
    fun wakeUp_callsDialAndStatus() = runBlocking {
        val dialServer = MockWebServer()
        dialServer.enqueue(MockResponse().setResponseCode(201))
        dialServer.start()

        val restServer = MockWebServer()
        restServer.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        restServer.start()

        try {
            val client = FireTvClient(
                httpClient = OkHttpClient(),
                useTls = false,
                dialPort = dialServer.port
            )
            client.wakeUp(
                host = restServer.hostName,
                port = restServer.port,
                apiKey = "0987654321",
                clientToken = "tok_123"
            )

            val dialReq = dialServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("POST", dialReq.method)
            assertEquals("/apps/FireTVRemote", dialReq.path)

            val statusReq = restServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("GET", statusReq.method)
            assertEquals("/v1/FireTV/status", statusReq.path)
            assertEquals("tok_123", statusReq.getHeader("x-client-token"))
        } finally {
            dialServer.shutdown()
            restServer.shutdown()
        }
    }

    @Test
    fun wakeUp_succeedsOn403StatusWhenUnpaired() = runBlocking {
        val dialServer = MockWebServer()
        dialServer.enqueue(MockResponse().setResponseCode(201))
        dialServer.start()

        val restServer = MockWebServer()
        restServer.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"description":"Request unauthorized, missing client token"}""")
        )
        restServer.start()

        try {
            val client = FireTvClient(
                httpClient = OkHttpClient(),
                useTls = false,
                dialPort = dialServer.port
            )
            client.wakeUp(
                host = restServer.hostName,
                port = restServer.port,
                apiKey = "0987654321",
                clientToken = "",
                pollAttempts = 1,
                settleMs = 0L
            )

            val dialReq = dialServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("POST", dialReq.method)
            assertEquals("/apps/FireTVRemote", dialReq.path)

            val statusReq = restServer.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("GET", statusReq.method)
            assertEquals("/v1/FireTV/status", statusReq.path)
        } finally {
            dialServer.shutdown()
            restServer.shutdown()
        }
    }

    @Test
    fun wakeUp_retriesStatusUntilReady() = runBlocking {
        val dialServer = MockWebServer()
        dialServer.enqueue(MockResponse().setResponseCode(201))
        dialServer.start()

        val restServer = MockWebServer()
        restServer.enqueue(MockResponse().setResponseCode(503))
        restServer.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        restServer.start()

        try {
            val client = FireTvClient(
                httpClient = OkHttpClient(),
                useTls = false,
                dialPort = dialServer.port
            )
            client.wakeUp(
                host = restServer.hostName,
                port = restServer.port,
                apiKey = "0987654321",
                clientToken = "tok_123",
                pollAttempts = 3,
                settleMs = 0L
            )

            assertEquals(1, dialServer.requestCount)
            assertEquals(2, restServer.requestCount)
        } finally {
            dialServer.shutdown()
            restServer.shutdown()
        }
    }

    @Test
    fun verifyToken_returnsTrueOn200AndFalseOn403() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        server.start()
        try {
            val client = FireTvClient(httpClient = OkHttpClient(), useTls = false)
            assertTrue(
                client.verifyToken(
                    host = server.hostName,
                    port = server.port,
                    apiKey = "0987654321",
                    clientToken = "tok_good"
                )
            )
            assertTrue(
                !client.verifyToken(
                    host = server.hostName,
                    port = server.port,
                    apiKey = "0987654321",
                    clientToken = "tok_bad"
                )
            )
            assertTrue(
                !client.verifyToken(
                    host = server.hostName,
                    port = server.port,
                    apiKey = "0987654321",
                    clientToken = ""
                )
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun fireTvConfigs_encodeDecodeRoundTrip() {
        val configs = mapOf(
            "AA:BB:CC:DD:EE:FF" to FireTvDeviceConfig(
                host = "192.168.0.2",
                port = 8443,
                clientToken = "tok_secret_123",
                apiKey = "custom_key"
            )
        )
        val encoded = encodeFireTvConfigs(configs)
        assertEquals(configs, decodeFireTvConfigs(encoded))

        assertEquals(emptyMap<String, FireTvDeviceConfig>(), decodeFireTvConfigs(null))
        assertEquals(emptyMap<String, FireTvDeviceConfig>(), decodeFireTvConfigs("   "))
        assertEquals(emptyMap<String, FireTvDeviceConfig>(), decodeFireTvConfigs("not json"))

        val partial = decodeFireTvConfigs("""{"dev1":{"host":"192.168.0.5","clientToken":"tok_abc"}}""")
        assertEquals(
            mapOf(
                "dev1" to FireTvDeviceConfig(
                    host = "192.168.0.5",
                    port = DEFAULT_FIRE_TV_PORT,
                    clientToken = "tok_abc",
                    apiKey = DEFAULT_FIRE_TV_API_KEY
                )
            ),
            partial
        )
    }
}
