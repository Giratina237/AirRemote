package com.atharok.btremote.domain.repositories

import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import kotlinx.coroutines.flow.Flow

interface FireTvVoiceRepository {
    fun discoverDevices(): Flow<List<DiscoveredFireTvDevice>>

    suspend fun requestPairingPin(host: String, port: Int, apiKey: String, friendlyName: String)

    suspend fun verifyPairingPin(host: String, port: Int, apiKey: String, pin: String): String

    suspend fun verifyToken(host: String, port: Int, apiKey: String, clientToken: String): Boolean

    suspend fun streamVoiceSession(
        config: FireTvDeviceConfig,
        onListeningStarted: () -> Unit,
        onFinishing: () -> Unit
    )
}
