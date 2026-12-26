package com.atharok.btremote.data.firetv

import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import com.atharok.btremote.domain.repositories.FireTvVoiceRepository
import kotlinx.coroutines.flow.Flow

class FireTvVoiceRepositoryImpl(
    private val client: FireTvClient,
    private val recorder: FireTvAudioRecorder,
    private val discovery: FireTvDiscovery
) : FireTvVoiceRepository {

    override fun discoverDevices(): Flow<List<DiscoveredFireTvDevice>> = discovery.discover()

    override suspend fun requestPairingPin(
        host: String,
        port: Int,
        apiKey: String,
        friendlyName: String
    ) {
        client.showAuthenticationChallenge(
            host = host,
            port = port,
            apiKey = apiKey,
            friendlyName = friendlyName
        )
    }

    override suspend fun verifyPairingPin(
        host: String,
        port: Int,
        apiKey: String,
        pin: String
    ): String {
        return client.verifyPin(
            host = host,
            port = port,
            apiKey = apiKey,
            pin = pin
        )
    }

    override suspend fun verifyToken(
        host: String,
        port: Int,
        apiKey: String,
        clientToken: String
    ): Boolean {
        return client.verifyToken(
            host = host,
            port = port,
            apiKey = apiKey,
            clientToken = clientToken
        )
    }

    override suspend fun streamVoiceSession(
        config: FireTvDeviceConfig,
        onListeningStarted: () -> Unit,
        onFinishing: () -> Unit
    ) {
        client.streamVoiceSession(
            config = config,
            pcmSource = recorder,
            onListeningStarted = onListeningStarted,
            onFinishing = onFinishing
        )
    }
}
