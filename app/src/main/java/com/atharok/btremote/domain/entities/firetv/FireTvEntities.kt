package com.atharok.btremote.domain.entities.firetv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

const val DEFAULT_FIRE_TV_PORT = 8080
const val DEFAULT_FIRE_TV_VOICE_PORT = 9090
const val DEFAULT_FIRE_TV_DIAL_PORT = 8009
const val DEFAULT_FIRE_TV_API_KEY = "0987654321"

data class FireTvDeviceConfig(
    val host: String = "",
    val port: Int = DEFAULT_FIRE_TV_PORT,
    val clientToken: String = "",
    val apiKey: String = DEFAULT_FIRE_TV_API_KEY
) {
    val isPaired: Boolean get() = host.isNotBlank() && clientToken.isNotBlank()
}

fun encodeFireTvConfigs(configs: Map<String, FireTvDeviceConfig>): String {
    return buildJsonObject {
        configs.forEach { (key, config) ->
            put(
                key,
                buildJsonObject {
                    put("host", config.host)
                    put("port", config.port)
                    put("clientToken", config.clientToken)
                    put("apiKey", config.apiKey)
                }
            )
        }
    }.toString()
}

fun decodeFireTvConfigs(jsonString: String?): Map<String, FireTvDeviceConfig> {
    if (jsonString.isNullOrBlank()) return emptyMap()
    return runCatching {
        val root = Json.parseToJsonElement(jsonString).jsonObject
        buildMap {
            root.forEach { (key, element) ->
                val obj = element.jsonObject
                put(
                    key,
                    FireTvDeviceConfig(
                        host = obj["host"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        port = obj["port"]?.jsonPrimitive?.intOrNull ?: DEFAULT_FIRE_TV_PORT,
                        clientToken = obj["clientToken"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        apiKey = obj["apiKey"]?.jsonPrimitive?.contentOrNull ?: DEFAULT_FIRE_TV_API_KEY
                    )
                )
            }
        }
    }.getOrDefault(emptyMap())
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
