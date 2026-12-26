/**
 * 远程 ASR 服务端运行状态、快照与网络地址扫描。
 *
 * 归属模块：remote
 */
package com.brycewg.asrkb.remote

import android.util.Log
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class RemoteAsrServerStatus { STOPPED, STARTING, RUNNING, ERROR }

internal enum class RemoteAsrSessionPhase { IDLE, RECORDING, PROCESSING }

internal enum class RemoteAsrAddressKind { TAILSCALE, VPN, WIFI, HOTSPOT, USB, OTHER }

internal data class RemoteAsrNetworkAddress(
    val host: String,
    val interfaceName: String,
    val kind: RemoteAsrAddressKind,
    val isIpv6: Boolean = false
) {
    val isTailscale: Boolean
        get() = kind == RemoteAsrAddressKind.TAILSCALE

    fun urlHost(): String = if (isIpv6) "[$host]" else host
}

internal data class RemoteAsrServerSnapshot(
    val status: RemoteAsrServerStatus = RemoteAsrServerStatus.STOPPED,
    val port: Int = 16482,
    val sessionPhase: RemoteAsrSessionPhase = RemoteAsrSessionPhase.IDLE,
    val activeProtocol: String? = null,
    val errorMessage: String? = null,
    val addresses: List<RemoteAsrNetworkAddress> = emptyList()
)

internal object RemoteAsrServerRuntime {
    private val _state = MutableStateFlow(RemoteAsrServerSnapshot())
    val state: StateFlow<RemoteAsrServerSnapshot> = _state.asStateFlow()

    internal fun markStarting(port: Int, addresses: List<RemoteAsrNetworkAddress> = RemoteNetworkAddresses.scan()) {
        _state.update {
            it.copy(
                status = RemoteAsrServerStatus.STARTING,
                port = port,
                sessionPhase = RemoteAsrSessionPhase.IDLE,
                activeProtocol = null,
                errorMessage = null,
                addresses = addresses
            )
        }
    }

    internal fun markRunning(port: Int, addresses: List<RemoteAsrNetworkAddress> = RemoteNetworkAddresses.scan()) {
        _state.update {
            it.copy(
                status = RemoteAsrServerStatus.RUNNING,
                port = port,
                sessionPhase = RemoteAsrSessionPhase.IDLE,
                activeProtocol = null,
                errorMessage = null,
                addresses = addresses
            )
        }
    }

    internal fun markError(
        port: Int,
        message: String?,
        addresses: List<RemoteAsrNetworkAddress> = RemoteNetworkAddresses.scan()
    ) {
        _state.update {
            it.copy(
                status = RemoteAsrServerStatus.ERROR,
                port = port,
                sessionPhase = RemoteAsrSessionPhase.IDLE,
                activeProtocol = null,
                errorMessage = message,
                addresses = addresses
            )
        }
    }

    internal fun markStopped() {
        _state.update {
            it.copy(
                status = RemoteAsrServerStatus.STOPPED,
                sessionPhase = RemoteAsrSessionPhase.IDLE,
                activeProtocol = null,
                errorMessage = null,
                addresses = emptyList()
            )
        }
    }

    internal fun setSessionPhase(phase: RemoteAsrSessionPhase) {
        _state.update { it.copy(sessionPhase = phase) }
    }

    internal fun setActiveProtocol(protocol: String?) {
        _state.update { it.copy(activeProtocol = protocol) }
    }

    internal fun updateAddresses(addresses: List<RemoteAsrNetworkAddress>) {
        _state.update { it.copy(addresses = addresses) }
    }
}

internal object RemoteNetworkAddresses {
    private const val TAG = "RemoteNetAddresses"
    private val EXCLUDED_PREFIXES = listOf(
        "rmnet",
        "v4-rmnet",
        "ccmni",
        "pdp",
        "dummy",
        "sit",
        "ip6tnl",
        "clat",
        "ip_vti"
    )
    private val TAILSCALE_INTERFACE_PREFIXES = arrayOf("tailscale", "tun", "utun")
    private val VPN_INTERFACE_PREFIXES = arrayOf("tailscale", "tun", "utun", "wg", "zt", "ppp")
    private val HOTSPOT_INTERFACE_PREFIXES = arrayOf("ap", "softap", "swlan")
    private val USB_INTERFACE_PREFIXES = arrayOf("rndis", "usb", "ncm")
    private val WIFI_INTERFACE_PREFIXES = arrayOf("wlan", "eth")

    internal fun scan(): List<RemoteAsrNetworkAddress> {
        val found = mutableListOf<RemoteAsrNetworkAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (networkInterface in interfaces) {
                try {
                    if (!networkInterface.isUp || networkInterface.isLoopback) continue
                    val interfaceName = networkInterface.name.orEmpty()
                    val normalizedName = interfaceName.lowercase(Locale.ROOT)
                    if (isExcludedInterface(normalizedName)) continue
                    for (address in networkInterface.inetAddresses) {
                        if (!isEligibleUnicast(address)) continue
                        val rawHost = address.hostAddress ?: continue
                        val host = rawHost.substringBefore('%')
                        if (host.isEmpty()) continue
                        val kind = classify(normalizedName, address, host) ?: continue
                        found += RemoteAsrNetworkAddress(
                            host = host,
                            interfaceName = interfaceName,
                            kind = kind,
                            isIpv6 = address is Inet6Address
                        )
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to inspect network interface", t)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to enumerate network interfaces", t)
        }
        return found
            .sortedWith(
                compareBy<RemoteAsrNetworkAddress> { kindPriority(it.kind) }
                    .thenBy { it.isIpv6 }
                    .thenBy { it.interfaceName }
                    .thenBy { it.host }
            )
            .distinctBy { it.host }
    }

    private fun kindPriority(kind: RemoteAsrAddressKind): Int = when (kind) {
        RemoteAsrAddressKind.TAILSCALE -> 0
        RemoteAsrAddressKind.WIFI -> 1
        RemoteAsrAddressKind.HOTSPOT -> 2
        RemoteAsrAddressKind.USB -> 3
        RemoteAsrAddressKind.VPN -> 4
        RemoteAsrAddressKind.OTHER -> 5
    }

    private fun isExcludedInterface(name: String): Boolean = name == "lo" || EXCLUDED_PREFIXES.any { name.startsWith(it) }

    private fun startsWithAny(name: String, prefixes: Array<String>): Boolean = prefixes.any { name.startsWith(it) }

    private fun isEligibleUnicast(address: InetAddress): Boolean {
        if (address !is Inet4Address && address !is Inet6Address) return false
        if (address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isMulticastAddress ||
            address.isAnyLocalAddress
        ) {
            return false
        }
        if (address is Inet4Address && address.hostAddress == "255.255.255.255") return false
        return true
    }

    private fun classify(
        interfaceName: String,
        address: InetAddress,
        host: String
    ): RemoteAsrAddressKind? {
        if (address is Inet4Address) {
            val octets = parseIpv4(host) ?: return null
            val isCgnat = octets[0] == 100 && octets[1] in 64..127
            val isPrivate = isRfc1918(octets)
            if (startsWithAny(interfaceName, TAILSCALE_INTERFACE_PREFIXES) && isCgnat) {
                return RemoteAsrAddressKind.TAILSCALE
            }
            if (startsWithAny(interfaceName, VPN_INTERFACE_PREFIXES)) return RemoteAsrAddressKind.VPN
            if (startsWithAny(interfaceName, HOTSPOT_INTERFACE_PREFIXES)) {
                return RemoteAsrAddressKind.HOTSPOT
            }
            if (startsWithAny(interfaceName, USB_INTERFACE_PREFIXES)) return RemoteAsrAddressKind.USB
            if (startsWithAny(interfaceName, WIFI_INTERFACE_PREFIXES)) return RemoteAsrAddressKind.WIFI
            if (isPrivate) return RemoteAsrAddressKind.OTHER
            return null
        }
        if (address is Inet6Address) {
            val isUla = isUlaIpv6(address)
            val isTailscaleV6 = isTailscaleIpv6(address)
            if (startsWithAny(interfaceName, TAILSCALE_INTERFACE_PREFIXES) && isTailscaleV6) {
                return RemoteAsrAddressKind.TAILSCALE
            }
            if (startsWithAny(interfaceName, VPN_INTERFACE_PREFIXES) && isUla) {
                return RemoteAsrAddressKind.VPN
            }
            if (startsWithAny(interfaceName, HOTSPOT_INTERFACE_PREFIXES) && isUla) {
                return RemoteAsrAddressKind.HOTSPOT
            }
            if (startsWithAny(interfaceName, WIFI_INTERFACE_PREFIXES) && isUla) {
                return RemoteAsrAddressKind.WIFI
            }
            return null
        }
        return null
    }

    private fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val value = parts[i].toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    private fun isRfc1918(octets: IntArray): Boolean {
        val first = octets[0]
        val second = octets[1]
        return first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168)
    }

    private fun isUlaIpv6(address: Inet6Address): Boolean {
        val bytes = address.address
        if (bytes.isEmpty()) return false
        return (bytes[0].toInt() and 0xFE) == 0xFC
    }

    private fun isTailscaleIpv6(address: Inet6Address): Boolean {
        val bytes = address.address
        if (bytes.size < 6) return false
        val prefix = intArrayOf(0xFD, 0x7A, 0x11, 0x5C, 0xA1, 0xE0)
        for (i in prefix.indices) {
            if ((bytes[i].toInt() and 0xFF) != prefix[i]) return false
        }
        return true
    }
}
