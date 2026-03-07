package com.example.localshare.data.repo

import android.content.Context
import com.example.localshare.data.db.AppDatabase
import com.example.localshare.data.model.PeerDto
import com.example.localshare.data.network.LocalServer
import com.example.localshare.data.network.NetworkUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HostState(
    val isHosting: Boolean = false,
    val ip: String = "",
    val port: Int = 8080,
    val token: String = "",
    val maxPeers: Int = 8
)

class HostServerManager(
    context: Context,
    db: AppDatabase
) {
    private val appContext = context.applicationContext
    private val server = LocalServer(appContext, db)

    private val _hostState = MutableStateFlow(HostState())
    val hostState: StateFlow<HostState> = _hostState.asStateFlow()

    val peers: StateFlow<List<PeerDto>> = server.peers

    suspend fun start(port: Int, token: String, hostDeviceName: String, maxPeers: Int) {
        val safeMaxPeers = maxPeers.coerceIn(1, 100)
        server.start(port = port, token = token, hostDeviceName = hostDeviceName, maxPeers = safeMaxPeers)

        var ip = NetworkUtils.getBestLanIp()
        repeat(12) {
            if (ip != "0.0.0.0") return@repeat
            delay(500)
            ip = NetworkUtils.getBestLanIp()
        }

        if (ip == "0.0.0.0") {
            val guesses = NetworkUtils.suggestedHostIps(appContext)
            ip = guesses.firstOrNull { it.startsWith("192.168.") && it.endsWith(".1") }
                ?: guesses.firstOrNull { it == "172.20.10.1" || it == "10.0.0.1" }
                ?: "192.168.43.1"
        }

        _hostState.value = HostState(
            isHosting = true,
            ip = ip,
            port = port,
            token = token,
            maxPeers = safeMaxPeers
        )
    }

    fun stop() {
        server.stop()
        _hostState.value = HostState()
    }
}
