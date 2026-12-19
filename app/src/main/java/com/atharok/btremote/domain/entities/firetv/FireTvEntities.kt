package com.atharok.btremote.domain.entities.firetv

import kotlinx.serialization.Serializable

const val DEFAULT_FIRE_TV_PORT = 8080
const val DEFAULT_FIRE_TV_VOICE_PORT = 9090
const val DEFAULT_FIRE_TV_DIAL_PORT = 8009
const val DEFAULT_FIRE_TV_API_KEY = "0987654321"

@Serializable
data class FireTvDeviceConfig(
    val host: String = "",
    val port: Int = DEFAULT_FIRE_TV_PORT,
    val clientToken: String = "",
    val apiKey: String = DEFAULT_FIRE_TV_API_KEY
) {
    val isPaired: Boolean get() = host.isNotBlank() && clientToken.isNotBlank()
}

data class DiscoveredFireTvDevice(
    val name: String,
    val host: String,
    val port: Int = DEFAULT_FIRE_TV_PORT
)

sealed interface FireTvVoiceState {
    data object Idle : FireTvVoiceState
    data object Connecting : FireTvVoiceState
    data object Listening : FireTvVoiceState
    data object Finishing : FireTvVoiceState
    data class Error(val message: String) : FireTvVoiceState
}

sealed interface FireTvPairingState {
    data object Idle : FireTvPairingState
    data object RequestingPin : FireTvPairingState
    data class WaitingForPin(val host: String) : FireTvPairingState
    data object VerifyingPin : FireTvPairingState
    data object Paired : FireTvPairingState
    data class Error(val message: String) : FireTvPairingState
}
