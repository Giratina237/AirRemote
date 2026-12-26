package com.atharok.btremote.domain.usecases

import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import com.atharok.btremote.domain.entities.firetv.FireTvDeviceConfig
import com.atharok.btremote.domain.repositories.DataStoreRepository
import com.atharok.btremote.domain.repositories.FireTvVoiceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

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
        deviceKey: String,
        config: FireTvDeviceConfig,
        onListeningStarted: () -> Unit,
        onFinishing: () -> Unit
    ) {
        var listeningStarted = false
        val trackedListeningStarted = {
            listeningStarted = true
            onListeningStarted()
        }
        try {
            fireTvVoiceRepository.streamVoiceSession(
                config = config,
                onListeningStarted = trackedListeningStarted,
                onFinishing = onFinishing
            )
        } catch (firstError: IOException) {
            // Only rediscover if the session never started listening (likely a stale DHCP IP).
            if (listeningStarted) throw firstError
            val refreshed = rediscoverConfig(config) ?: throw firstError
            if (deviceKey.isNotBlank()) {
                dataStoreRepository.saveFireTvConfig(deviceKey, refreshed)
            }
            fireTvVoiceRepository.streamVoiceSession(
                config = refreshed,
                onListeningStarted = trackedListeningStarted,
                onFinishing = onFinishing
            )
        }
    }

    private suspend fun rediscoverConfig(config: FireTvDeviceConfig): FireTvDeviceConfig? {
        val triedHosts = mutableSetOf(config.host.trim())
        return withTimeoutOrNull(REDISCOVERY_TIMEOUT_MS) {
            discoverDevices().mapNotNull { devices ->
                for (device in devices) {
                    val host = device.host.trim()
                    if (host.isBlank() || !triedHosts.add(host)) continue
                    val matches = fireTvVoiceRepository.verifyToken(
                        host = host,
                        port = device.port,
                        apiKey = config.apiKey,
                        clientToken = config.clientToken
                    )
                    if (matches) {
                        return@mapNotNull config.copy(host = host, port = device.port)
                    }
                }
                null
            }.firstOrNull()
        }
    }

    companion object {
        private const val REDISCOVERY_TIMEOUT_MS = 6_000L
    }
}
