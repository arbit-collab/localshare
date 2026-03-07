package com.example.localshare.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.localshare.LocalShareApp
import com.example.localshare.data.model.CallFrame
import com.example.localshare.data.model.PairingInfo
import com.example.localshare.data.network.NetworkUtils
import com.example.localshare.data.session.AppThemeMode
import com.example.localshare.data.session.SessionStore
import com.example.localshare.service.HostForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LocalShareViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as LocalShareApp).container.repository
    private val sessionStore = SessionStore(application)

    val hostState = repository.hostState
    val peers = repository.peers
    val messages = repository.messages
    val reactions = repository.reactions
    val notes = repository.notes
    val files = repository.files
    val transfers = repository.transfers
    val connection = repository.connection
    val roomId = repository.currentRoomId
    val incomingCallFrames = repository.incomingCallFrames
    val removedByHostEvents = repository.removedByHostEvents
    val sessionEndedEvents = repository.sessionEndedEvents

    private val _sessionName = MutableStateFlow("")
    val sessionName: StateFlow<String> = _sessionName.asStateFlow()

    private val _nameLocked = MutableStateFlow(false)
    val nameLocked: StateFlow<Boolean> = _nameLocked.asStateFlow()

    private val _themeMode = MutableStateFlow(AppThemeMode.SYSTEM)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    val suggestedIps: StateFlow<List<String>> = kotlinx.coroutines.flow.flow {
        emit(NetworkUtils.suggestedHostIps(application))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        val savedName = sessionStore.getSessionName()
        if (savedName.isNotBlank()) {
            _sessionName.value = savedName
            _nameLocked.value = true
        }
        _themeMode.value = sessionStore.getThemeMode()
    }

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        sessionStore.saveThemeMode(mode)
    }

    fun lockSessionName(name: String): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return false
        if (_nameLocked.value) return _sessionName.value == clean
        _sessionName.value = clean
        _nameLocked.value = true
        sessionStore.saveSessionName(clean)
        return true
    }

    fun isWifiConnected(): Boolean {
        return NetworkUtils.isWifiConnected(getApplication())
    }

    fun isSameNetworkAsHost(hostIp: String): Boolean {
        return NetworkUtils.isSameLocalNetwork(hostIp.trim())
    }

    private fun requireSessionName(): String {
        return _sessionName.value.takeIf { it.isNotBlank() }
            ?: error("Session name not set")
    }

    fun startHosting(port: Int, token: String, maxPeers: Int) {
        if (!_nameLocked.value) return
        HostForegroundService.start(getApplication(), port, token, requireSessionName(), maxPeers)
    }

    fun stopHosting() {
        HostForegroundService.stop(getApplication())
    }

    fun connectToHost(baseUrl: String, token: String, onResult: (Boolean, String) -> Unit) {
        if (!_nameLocked.value) return
        viewModelScope.launch {
            val error = repository.connectToHost(baseUrl = baseUrl, token = token, deviceName = requireSessionName())
            onResult(error == null, error.orEmpty())
        }
    }

    fun removePeer(peerId: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(repository.removePeer(peerId))
        }
    }

    fun endSession(saveCopy: Boolean, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val savedAt = repository.endSession(saveCopy)
            _sessionName.value = ""
            _nameLocked.value = false
            onDone(savedAt)
        }
    }

    fun setRoom(room: String) {
        repository.setRoom(room)
    }

    fun sendMessage(
        body: String,
        targetDevice: String,
        replyToMessageKey: String = "",
        replyToSender: String = "",
        replyToBody: String = ""
    ) {
        if (body.isBlank()) return
        viewModelScope.launch {
            repository.sendMessage(
                body = body,
                sender = requireSessionName(),
                targetDevice = targetDevice,
                replyToMessageKey = replyToMessageKey,
                replyToSender = replyToSender,
                replyToBody = replyToBody
            )
        }
    }

    fun sendReaction(messageKey: String, emoji: String, targetDevice: String) {
        if (messageKey.isBlank() || emoji.isBlank()) return
        viewModelScope.launch {
            repository.sendReaction(
                messageKey = messageKey,
                emoji = emoji,
                targetDevice = targetDevice,
                sender = requireSessionName()
            )
        }
    }

    fun sendCallSignal(type: String, targetDevice: String, callId: String) {
        val frame = CallFrame(
            type = type,
            sender = requireSessionName(),
            targetDevice = targetDevice,
            callId = callId,
            timestamp = System.currentTimeMillis()
        )
        viewModelScope.launch {
            repository.sendCallFrame(frame)
        }
    }

    fun sendCallAudioChunk(chunk: ByteArray, targetDevice: String, callId: String) {
        val payload = Base64.encodeToString(chunk, Base64.NO_WRAP)
        val frame = CallFrame(
            type = "audio",
            sender = requireSessionName(),
            targetDevice = targetDevice,
            callId = callId,
            audioBase64 = payload,
            timestamp = System.currentTimeMillis()
        )
        viewModelScope.launch {
            repository.sendCallFrame(frame)
        }
    }

    fun sendNote(jsonText: String) {
        if (jsonText.isBlank()) return
        viewModelScope.launch {
            repository.sendNote(jsonPayload = jsonText, sender = requireSessionName())
        }
    }

    fun uploadFile(uri: Uri, targetDevice: String) {
        viewModelScope.launch {
            repository.uploadFile(uri, targetDevice)
        }
    }
    fun uploadFiles(uris: List<Uri>, targetDevice: String) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            repository.uploadFiles(uris, targetDevice)
        }
    }

    fun downloadFile(fileId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            onResult(repository.downloadFile(fileId))
        }
    }

    fun prefetchInlineMedia(fileId: String) {
        viewModelScope.launch {
            repository.ensureInlineMedia(fileId)
        }
    }

    fun ensureInlineMedia(fileId: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            onResult(repository.ensureInlineMedia(fileId))
        }
    }

    fun saveFileToSaf(fileId: String, destinationUri: Uri, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = repository.saveFileToSaf(fileId, destinationUri)
            onResult(ok)
        }
    }

    fun buildPairingPayload(): String {
        val state = hostState.value
        if (!state.isHosting) return ""
        val baseUrl = "http://${state.ip}:${state.port}"
        return "LOCALSHARE|$baseUrl|${state.token}"
    }

    fun parsePairingPayload(raw: String): PairingInfo? {
        val clean = raw.trim()
        if (clean.startsWith("LOCALSHARE|")) {
            val parts = clean.split("|")
            if (parts.size >= 3) {
                val base = parts[1]
                val token = parts[2]
                val port = base.substringAfterLast(':', "8080").toIntOrNull() ?: 8080
                return PairingInfo(baseUrl = base, token = token, port = port)
            }
        }

        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            val (base, token) = clean.split("?token=").let {
                it[0] to it.getOrNull(1).orEmpty()
            }
            if (token.isNotBlank()) {
                val port = base.substringAfterLast(':', "8080").toIntOrNull() ?: 8080
                return PairingInfo(baseUrl = base, token = token, port = port)
            }
        }

        return null
    }

    override fun onCleared() {
        super.onCleared()
        repository.close()
    }
}

