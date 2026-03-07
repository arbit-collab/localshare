package com.example.localshare.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

object NetworkUtils {
    fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        return "$manufacturer $model".trim().ifBlank { "Android Device" }
    }

    fun getBestLanIp(): String {
        val best = privateLanCandidates().firstOrNull { scoreCandidate(it) >= 20 }
        return best?.ip ?: "0.0.0.0"
    }

    fun allIpv4(): List<String> = allIpv4WithInterface().map { it.ip }.distinct()

    fun isSameLocalNetwork(hostIp: String): Boolean {
        val hostSubnet = subnet24(hostIp) ?: return false
        return allIpv4().any { localIp -> subnet24(localIp) == hostSubnet }
    }

    fun isWifiConnected(context: Context): Boolean {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false

        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun bindProcessToWifi(context: Context): Boolean {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false

        val wifiNetwork = cm.allNetworks.firstOrNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } ?: return false

        return runCatching { cm.bindProcessToNetwork(wifiNetwork) }.getOrDefault(false)
    }

    fun clearProcessNetworkBinding(context: Context) {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        runCatching { cm.bindProcessToNetwork(null) }
    }

    fun suggestedHostIps(context: Context): List<String> {
        val result = linkedSetOf<String>()
        val localIps = allIpv4().toSet()

        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wifiGateways = linkedSetOf<String>()

        cm?.allNetworks?.forEach { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@forEach
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@forEach

            val props = cm.getLinkProperties(network) ?: return@forEach
            props.routes.forEach { route ->
                val host = route.gateway?.hostAddress?.trim().orEmpty()
                if (isLikelyIpv4(host)) wifiGateways += host
            }
        }

        wifiGateways.forEach { gateway ->
            if (gateway !in localIps) result += gateway
            addSubnetHeuristics(result, gateway)
        }

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiInfo = runCatching { wifiManager?.connectionInfo }.getOrNull()
        val currentSsid = normalizeSsid(wifiInfo)

        val dhcp = wifiManager?.dhcpInfo
        if (dhcp != null && dhcp.gateway != 0) {
            val gateway = intToIp(dhcp.gateway)
            if (gateway !in localIps) result += gateway
            addSubnetHeuristics(result, gateway)
        }

        if (!currentSsid.isNullOrBlank() && currentSsid != "<unknown ssid>") {
            val ipAddress = wifiInfo?.ipAddress ?: 0
            if (ipAddress != 0) {
                val localIp = intToIp(ipAddress)
                addSubnetHeuristics(result, localIp)
            }
        }

        privateLanCandidates().forEach { candidate ->
            addSubnetHeuristics(result, candidate.ip)
        }

        result += "192.168.43.1"
        result += "192.168.137.1"
        result += "192.168.1.1"
        result += "10.0.0.1"
        result += "172.20.10.1"

        // Show top-ranked local addresses next, then all local addresses last.
        privateLanCandidates()
            .filter { scoreCandidate(it) >= 20 }
            .forEach { candidate -> result += candidate.ip }

        privateLanCandidates().forEach { candidate -> result += candidate.ip }

        return result.filter { it.isNotBlank() }.take(20)
    }

    private fun privateLanCandidates(): List<InterfaceIp> {
        return allIpv4WithInterface()
            .filter { isPrivateIpv4(it.ip) }
            .sortedByDescending { scoreCandidate(it) }
    }

    private fun scoreCandidate(candidate: InterfaceIp): Int {
        val iface = candidate.iface.lowercase()
        val ip = candidate.ip

        var score = 0
        if (iface.contains("softap") || iface.contains("ap")) score += 120
        if (iface.contains("wlan") || iface.contains("wifi")) score += 90
        if (iface.contains("eth")) score += 20
        if (ip.startsWith("192.168.")) score += 35
        if (ip.endsWith(".1")) score += 20

        if (iface.contains("rmnet") || iface.contains("ccmni") || iface.contains("wwan") || iface.contains("cell")) score -= 120
        if (iface.contains("pdp") || iface.contains("tun") || iface.contains("vpn")) score -= 120
        if (iface.contains("docker") || iface.contains("veth") || iface.contains("lo")) score -= 80

        return score
    }

    private fun allIpv4WithInterface(): List<InterfaceIp> {
        val interfaces = runCatching { Collections.list(NetworkInterface.getNetworkInterfaces()) }
            .getOrDefault(emptyList())

        return interfaces
            .filter { runCatching { it.isUp }.getOrDefault(false) }
            .flatMap { netIf ->
                Collections.list(netIf.inetAddresses)
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    .mapNotNull { address ->
                        val host = address.hostAddress?.trim().orEmpty()
                        if (host.isBlank()) null else InterfaceIp(netIf.name.orEmpty(), host)
                    }
            }
    }

    private fun subnet24(ip: String): String? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        return "${parts[0]}.${parts[1]}.${parts[2]}"
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        return ip.startsWith("10.") ||
            ip.startsWith("192.168.") ||
            ip.startsWith("172.16.") ||
            ip.startsWith("172.17.") ||
            ip.startsWith("172.18.") ||
            ip.startsWith("172.19.") ||
            ip.startsWith("172.20.") ||
            ip.startsWith("172.21.") ||
            ip.startsWith("172.22.") ||
            ip.startsWith("172.23.") ||
            ip.startsWith("172.24.") ||
            ip.startsWith("172.25.") ||
            ip.startsWith("172.26.") ||
            ip.startsWith("172.27.") ||
            ip.startsWith("172.28.") ||
            ip.startsWith("172.29.") ||
            ip.startsWith("172.30.") ||
            ip.startsWith("172.31.")
    }

    private fun intToIp(value: Int): String {
        return (value and 0xFF).toString() + "." +
            ((value shr 8) and 0xFF) + "." +
            ((value shr 16) and 0xFF) + "." +
            ((value shr 24) and 0xFF)
    }

    private fun addSubnetHeuristics(result: MutableSet<String>, ip: String) {
        val subnet = ip.substringBeforeLast('.', "")
        if (subnet.isBlank()) return
        result += "$subnet.1"
        result += "$subnet.43"
        result += "$subnet.100"
        result += "$subnet.137"
        result += "$subnet.254"
    }

    private fun isLikelyIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { it.toIntOrNull() != null }
    }

    private fun normalizeSsid(info: WifiInfo?): String? {
        return info?.ssid?.trim()?.removePrefix("\"")?.removeSuffix("\"")
    }

    private data class InterfaceIp(
        val iface: String,
        val ip: String
    )
}
