package com.mirrly.tgproxy.core

/**
 * Snapshot of Android NetworkCapabilities flags extracted strictly inside
 * ConnectivityManager.NetworkCallback without synchronous ConnectivityManager queries.
 */
data class NetworkCapabilitySignal(
    val hasInternet: Boolean,
    val isVpn: Boolean,
    val hasWifi: Boolean,
    val hasEthernet: Boolean,
    val hasCellular: Boolean,
    val isValidated: Boolean,
    val isNotSuspended: Boolean,
    val isNotMetered: Boolean,
    val isNotRoaming: Boolean,
    val isNotCongested: Boolean,
    val linkDownstreamBandwidthKbps: Int = 0,
    val linkUpstreamBandwidthKbps: Int = 0
)

/**
 * Snapshot of Android LinkProperties fields used for cellular tethering/hotspot detection.
 */
data class NetworkLinkSignal(
    val hostAddresses: List<String> = emptyList(),
    val gatewayAddresses: List<String> = emptyList(),
    val dnsAddresses: List<String> = emptyList(),
    val interfaceName: String = "",
    val domains: String = ""
)

/**
 * Pure policy for classifying Android network capabilities and LinkProperties,
 * ensuring external VPN interfaces (TRANSPORT_VPN) never falsely mark SOCKS5/MTProto offline.
 */
object NetworkCapabilityPolicy {

    private val hotspotIpv4Prefixes = arrayOf(
        "192.168.43.",  // Android AOSP default
        "192.168.42.",  // USB tethering
        "192.168.44.",  // Alternative tethering
        "192.168.49.",  // Wi-Fi Direct
        "192.168.50.",  // Xiaomi / Redmi tethering
        "192.168.137.", // Windows / Xiaomi tethering
        "192.168.173.", // Xiaomi tethering
        "192.168.225.", // Jio / Spreadtrum / Mediatek tethering
        "192.168.240.", // MediaTek custom tethering
        "192.168.241.", // MediaTek custom tethering
        "192.168.242.", // MediaTek custom tethering
        "172.20.10.",   // iOS Personal Hotspot
        "172.20.",      // Mobile hotspot class B
        "10.42.0."      // Linux network-manager hotspot
    )

    private val cellularDnsPrefixes = arrayOf(
        "217.66.",   // MTS IPv4
        "83.149.",   // MegaFon IPv4
        "217.118.",  // Beeline IPv4
        "212.1.",    // Tele2 IPv4
        "109.105."   // Yota IPv4
    )

    private val cellularIpv6Prefixes = arrayOf(
        "2a02:2698:", // MTS IPv6
        "2a02:269c:", // MTS IPv6
        "2a02:2168:", // MegaFon IPv6
        "2a00:1028:", // Beeline IPv6
        "2a00:1fa"    // Tele2 IPv6
    )

    private val tetheringInterfaceTokens = arrayOf(
        "rndis", "p2p", "bt-pan", "swlan", "ap0", "usb", "ncm", "cdc"
    )

    private val operatorDomainTokens = arrayOf(
        "mts", "megafon", "beeline", "tele2"
    )

    fun isValidated(signal: NetworkCapabilitySignal): Boolean {
        if (!signal.hasInternet) return false
        return signal.isVpn || signal.isValidated
    }

    fun isNotSuspended(signal: NetworkCapabilitySignal): Boolean {
        // VPN NetworkCapabilities on Android can omit NOT_SUSPENDED while traffic is active.
        return signal.isVpn || signal.isNotSuspended
    }

    fun hasUsableInternet(signal: NetworkCapabilitySignal): Boolean =
        signal.hasInternet && isValidated(signal) && isNotSuspended(signal)

    fun hasLinkHotspotEvidence(link: NetworkLinkSignal?): Boolean {
        if (link == null) return false
        if (link.hostAddresses.any { ip -> hotspotIpv4Prefixes.any { ip.startsWith(it) } }) return true
        if (link.gatewayAddresses.any { gw -> hotspotIpv4Prefixes.any { gw.startsWith(it) } }) return true
        if (link.dnsAddresses.any { dns -> cellularDnsPrefixes.any { dns.startsWith(it) } }) return true
        if (link.hostAddresses.any { ip ->
                val lower = ip.lowercase()
                cellularIpv6Prefixes.any { lower.startsWith(it) }
            }
        ) return true
        if (link.gatewayAddresses.any { gw ->
                val lower = gw.lowercase()
                cellularIpv6Prefixes.any { lower.startsWith(it) }
            }
        ) return true
        val iface = link.interfaceName.lowercase()
        if (tetheringInterfaceTokens.any { iface.contains(it) }) return true
        val domains = link.domains.lowercase()
        if (operatorDomainTokens.any { domains.contains(it) }) return true
        return false
    }

    fun isMobileHotspot(
        signal: NetworkCapabilitySignal?,
        link: NetworkLinkSignal?,
        forcedMobile: Boolean
    ): Boolean {
        if (forcedMobile) return true
        // External VPNs often omit NOT_METERED even over Wi-Fi; only infer meteredness
        // from !NOT_METERED on non-VPN networks or when cellular transport is present.
        if (signal != null && (!signal.isVpn || signal.hasCellular) && !signal.isNotMetered) {
            return true
        }
        return hasLinkHotspotEvidence(link)
    }

    fun extractNetworkTypeName(
        signal: NetworkCapabilitySignal,
        link: NetworkLinkSignal?,
        forcedMobile: Boolean
    ): String {
        val isHotspot = isMobileHotspot(signal, link, forcedMobile)
        return when {
            signal.hasWifi -> if (isHotspot) "Mobile Hotspot (LTE/5G)" else "Wi-Fi"
            signal.hasEthernet -> "Ethernet"
            signal.hasCellular -> "Mobile LTE/5G"
            signal.isVpn -> "VPN"
            else -> "Active Network"
        }
    }

    fun extractTransport(
        signal: NetworkCapabilitySignal,
        link: NetworkLinkSignal?,
        forcedMobile: Boolean
    ): NetworkTransport {
        val isHotspot = isMobileHotspot(signal, link, forcedMobile)
        return when {
            signal.hasWifi -> if (isHotspot) NetworkTransport.CELLULAR else NetworkTransport.WIFI
            signal.hasEthernet -> NetworkTransport.ETHERNET
            signal.hasCellular -> NetworkTransport.CELLULAR
            signal.isVpn -> NetworkTransport.VPN
            else -> NetworkTransport.OTHER
        }
    }

    fun buildEnvironment(
        signal: NetworkCapabilitySignal,
        link: NetworkLinkSignal?,
        forcedMobile: Boolean,
        isStateSuspended: Boolean
    ): NetworkEnvironment {
        val isHotspot = isMobileHotspot(signal, link, forcedMobile)
        val transport = extractTransport(signal, link, forcedMobile)
        val isMetered = ((!signal.isVpn || signal.hasCellular) && !signal.isNotMetered) || isHotspot
        return NetworkEnvironment(
            validated = isValidated(signal),
            suspended = isStateSuspended || !isNotSuspended(signal),
            metered = isMetered,
            roaming = transport == NetworkTransport.CELLULAR && !signal.isNotRoaming,
            congested = !signal.isNotCongested,
            transport = transport,
            estimatedDownKbps = ((signal.linkDownstreamBandwidthKbps.coerceAtLeast(0) + 2500) / 5000) * 5000,
            estimatedUpKbps = ((signal.linkUpstreamBandwidthKbps.coerceAtLeast(0) + 2500) / 5000) * 5000
        )
    }
}
