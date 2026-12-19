package com.atharok.btremote.domain.usecases

import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import com.atharok.btremote.domain.repositories.DataStoreRepository
import com.atharok.btremote.domain.repositories.FireTvVoiceRepository
import kotlinx.coroutines.flow.Flow

class FireTvVoiceUseCase(
    private val fireTvVoiceRepository: FireTvVoiceRepository,
    private val dataStoreRepository: DataStoreRepository
) {
    val fireTvConfigsFlow: Flow<Map<String, FireTvDeviceConfig>>
        get() = dataStoreRepository.fireTvConfigsFlow

    fun discoverDevices(): Flow<List<DiscoveredFireTvDevice>> =
        fireTvVoiceRepository.discoverDevices()

    suspend fun requestPairingPin(host: String, port: Int, apiKey: String, friendlyName: String) {
        fireTvVoiceRepository.requestPairingPin(host, port, apiKey, friendlyName)
    }

    suspend fun verifyPairingPin(host: String, port: Int, apiKey: String, pin: String): String {
        return fireTvVoiceRepository.verifyPairingPin(host, port, apiKey, pin)
    }

    suspend fun saveFireTvConfig(deviceKey: String, config: FireTvDeviceConfig) {
        dataStoreRepository.saveFireTvConfig(deviceKey, config)
    }

    suspend fun removeFireTvConfig(deviceKey: String) {
        dataStoreRepository.removeFireTvConfig(deviceKey)
    }

    suspend fun streamVoiceSession(
        config: FireTvDeviceConfig,
        onListeningStarted: () -> Unit,
        onFinishing: () -> Unit
    ) {
        fireTvVoiceRepository.streamVoiceSession(
            config = config,
            onListeningStarted = onListeningStarted,
            onFinishing = onFinishing
        )
    }
}
