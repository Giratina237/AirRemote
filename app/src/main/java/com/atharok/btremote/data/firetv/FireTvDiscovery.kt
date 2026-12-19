package com.atharok.btremote.data.firetv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_DIAL_PORT
import com.atharok.btremote.domain.entities.firetv.DEFAULT_FIRE_TV_PORT
import com.atharok.btremote.domain.entities.firetv.DiscoveredFireTvDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

class FireTvDiscovery(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private const val WHISPERPLAY_SERVICE_TYPE = "_amzn-wplay._tcp."
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private val DIAL_MSEARCH = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: urn:dial-multiscreen-org:service:dial:1\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
    }

    fun discover(): Flow<List<DiscoveredFireTvDevice>> = callbackFlow {
        val found = LinkedHashMap<String, DiscoveredFireTvDevice>()
        fun publish(device: DiscoveredFireTvDevice) {
            if (device.host.isBlank()) return
            synchronized(found) {
                found[device.host] = device
                trySend(found.values.toList())
            }
        }

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("AirRemoteFireTvDiscovery")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        // 1) mDNS / NSD for Amazon WhisperPlay service (_amzn-wplay._tcp.)
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = resolveHostAddress(info) ?: return
                        val friendlyName = info.attributes["n"]
                            ?.let { String(it, Charsets.UTF_8).trim() }
                            ?.takeIf { it.isNotBlank() }
                        val name = friendlyName ?: info.serviceName.ifBlank { host }
                        publish(DiscoveredFireTvDevice(name = name, host = host, port = DEFAULT_FIRE_TV_PORT))
                    }
                })
            }
        }

        runCatching {
            nsdManager?.discoverServices(WHISPERPLAY_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        }

        // 2) SSDP M-SEARCH for DIAL devices (Fire TV exposes DIAL on port 8009)
        val ssdpJob = launch(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply {
                    soTimeout = 1500
                    broadcast = true
                }
                val group = InetAddress.getByName(SSDP_ADDRESS)
                socket.send(DatagramPacket(DIAL_MSEARCH, DIAL_MSEARCH.size, group, SSDP_PORT))

                val rxBuf = ByteArray(4096)
                val deadline = System.currentTimeMillis() + 5000L
                while (isActive && System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(rxBuf, rxBuf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break
                    }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val location = parseHeader(text, "LOCATION") ?: continue
                    val uri = runCatching { URI(location) }.getOrNull() ?: continue
                    val host = uri.host ?: packet.address?.hostAddress ?: continue
                    val xml = fetchText(location).orEmpty()
                    val friendlyName = extractXmlTag(xml, "friendlyName")
                    val manufacturer = extractXmlTag(xml, "manufacturer")
                    val isLikelyFireTv = uri.port == DEFAULT_FIRE_TV_DIAL_PORT ||
                        manufacturer.contains("Amazon", ignoreCase = true) ||
                        friendlyName.contains("Fire", ignoreCase = true)
                    if (isLikelyFireTv) {
                        publish(
                            DiscoveredFireTvDevice(
                                name = friendlyName.ifBlank { host },
                                host = host,
                                port = DEFAULT_FIRE_TV_PORT
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // Best-effort discovery; manual IP entry remains available.
            } finally {
                socket?.close()
            }
        }

        awaitClose {
            ssdpJob.cancel()
            runCatching { nsdManager?.stopServiceDiscovery(discoveryListener) }
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveHostAddress(info: NsdServiceInfo): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull()?.hostAddress ?: info.host?.hostAddress
        } else {
            info.host?.hostAddress
        }
    }

    private fun parseHeader(response: String, headerName: String): String? {
        return response.lineSequence()
            .firstOrNull { it.startsWith("$headerName:", ignoreCase = true) }
            ?.substringAfter(":")
            ?.trim()
    }

    private fun fetchText(url: String): String? {
        return runCatching {
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun extractXmlTag(xml: String, tag: String): String {
        val open = "<$tag>"
        val close = "</$tag>"
        val start = xml.indexOf(open, ignoreCase = true)
        if (start < 0) return ""
        val end = xml.indexOf(close, start + open.length, ignoreCase = true)
        if (end < 0) return ""
        return xml.substring(start + open.length, end).trim()
    }
}
