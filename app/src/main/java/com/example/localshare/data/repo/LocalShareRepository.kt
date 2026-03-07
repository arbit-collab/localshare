package com.example.localshare.data.repo

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.example.localshare.data.db.AppDatabase
import com.example.localshare.data.db.FileEntity
import com.example.localshare.data.db.MessageEntity
import com.example.localshare.data.db.NoteEntity
import com.example.localshare.data.db.ReactionEntity
import com.example.localshare.data.db.TransferEntity
import com.example.localshare.data.model.CallFrame
import com.example.localshare.data.model.ChatEnvelope
import com.example.localshare.data.model.NotePayload
import com.example.localshare.data.model.PairingInfo
import com.example.localshare.data.model.PeerDto
import com.example.localshare.data.model.TransferDirection
import com.example.localshare.data.model.TransferStatus
import com.example.localshare.data.network.LocalApiClient
import com.example.localshare.data.network.NetworkUtils
import com.example.localshare.data.session.SessionStore
import com.example.localshare.service.AppVisibilityTracker
import com.example.localshare.service.ChatNotificationHelper
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashSet
import java.util.Locale
import java.util.UUID

class LocalShareRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val hostManager: HostServerManager,
    private val apiClient: LocalApiClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val sessionStore = SessionStore(context)

    private val _connection = MutableStateFlow<PairingInfo?>(null)
    val connection: StateFlow<PairingInfo?> = _connection.asStateFlow()

    private val _currentRoomId = MutableStateFlow("main")
    val currentRoomId: StateFlow<String> = _currentRoomId.asStateFlow()

    private val _peers = MutableStateFlow<List<PeerDto>>(emptyList())
    val peers: StateFlow<List<PeerDto>> = _peers.asStateFlow()

    private val _incomingCallFrames = MutableSharedFlow<CallFrame>(extraBufferCapacity = 128)
    val incomingCallFrames: SharedFlow<CallFrame> = _incomingCallFrames.asSharedFlow()

    private val _removedByHostEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val removedByHostEvents: SharedFlow<Unit> = _removedByHostEvents.asSharedFlow()

    private val _sessionEndedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val sessionEndedEvents: SharedFlow<Unit> = _sessionEndedEvents.asSharedFlow()

    val hostState: StateFlow<HostState> = hostManager.hostState

    val messages = _currentRoomId.flatMapLatest { db.messageDao().observeRoom(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reactions = _currentRoomId.flatMapLatest { db.reactionDao().observeRoom(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes = _currentRoomId.flatMapLatest { db.noteDao().observeRoom(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val files = db.fileDao().observeAll()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val transfers = db.transferDao().observeAll()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var wsSession: DefaultClientWebSocketSession? = null
    private var wsJob: Job? = null
    private var peersPollingJob: Job? = null
    private var messagesPollingJob: Job? = null

    private var callWsSession: DefaultClientWebSocketSession? = null
    private var callWsJob: Job? = null

    private var selfDeviceName: String = ""
    private val notifications = ChatNotificationHelper(context)
    private var lastMessageSyncTs: Long = 0L

    private val seenEnvelopeIds = LinkedHashSet<String>()

    init {
        scope.launch {
            hostManager.peers.collect { hostPeers ->
                if (hostState.value.isHosting) {
                    _peers.value = hostPeers
                }
            }
        }
    }

    suspend fun startHosting(port: Int, token: String, deviceName: String, maxPeers: Int) {
        hostManager.start(port = port, token = token, hostDeviceName = deviceName, maxPeers = maxPeers)
        val state = hostManager.hostState.value
        val baseUrl = "http://127.0.0.1:${state.port}"
        connectToHost(baseUrl = baseUrl, token = token, deviceName = deviceName)
    }

    fun stopHosting() {
        hostManager.stop()
    }

    suspend fun connectToHost(baseUrl: String, token: String, deviceName: String): String? {
        val isLoopback = baseUrl.contains("127.0.0.1") || baseUrl.contains("localhost")
        if (!isLoopback) {
            // Some Android 10 ROMs prefer cellular for socket traffic unless we pin to Wi-Fi.
            NetworkUtils.bindProcessToWifi(context)
        }

        apiClient.configure(baseUrl = baseUrl, token = token, name = deviceName)

        val joinCheck = runCatching {
            var lastError: Throwable? = null
            repeat(8) { attempt ->
                val result = runCatching { apiClient.checkJoinAllowed(deviceName) }
                if (result.isSuccess) return@runCatching result.getOrThrow()
                lastError = result.exceptionOrNull()
                if (attempt < 7) delay((attempt + 1) * 450L)
            }
            throw (lastError ?: IllegalStateException("Join check failed"))
        }.getOrElse { err ->
            val raw = err.message.orEmpty()
            return if (raw.contains("401")) {
                "Invalid pair token. Use the same token on host and joiner."
            } else {
                "Unable to reach host. Ensure both phones are on the same hotspot and mobile data fallback is off."
            }
        }

        if (!joinCheck.allowed) {
            val reason = joinCheck.reason.ifBlank { "Host rejected join request." }
            return reason
        }

        teardownRealtimeConnections(clearConnection = false)
        clearSessionDataInternal()

        selfDeviceName = deviceName
        _connection.value = PairingInfo(baseUrl = baseUrl, token = token)
        sessionStore.saveConnection(baseUrl = baseUrl, token = token, sessionName = deviceName)
        lastMessageSyncTs = (System.currentTimeMillis() - 5_000L).coerceAtLeast(0L)

        startWsLoop()
        startCallWsLoop()
        startPeersPolling()
        startMessagesPolling()
        syncNotes()
        syncFiles()

        return null
    }

    suspend fun endSession(saveCopy: Boolean): String? {
        val exportPath = if (saveCopy) exportSessionCopy() else null

        teardownRealtimeConnections(clearConnection = true)
        hostManager.stop()
        clearSessionDataInternal()

        selfDeviceName = ""
        lastMessageSyncTs = 0L
        sessionStore.clearSession()
        NetworkUtils.clearProcessNetworkBinding(context)

        return exportPath
    }

    fun setRoom(roomId: String) {
        _currentRoomId.value = roomId
    }

    suspend fun sendMessage(
        body: String,
        sender: String,
        targetDevice: String,
        replyToMessageKey: String = "",
        replyToSender: String = "",
        replyToBody: String = ""
    ) {
        val room = currentRoomId.value
        val now = System.currentTimeMillis()
        val envelopeId = UUID.randomUUID().toString()

        markSeen(envelopeId)

        db.messageDao().insert(
            MessageEntity(
                dedupeKey = envelopeId,
                roomId = room,
                sender = sender,
                receiver = targetDevice,
                body = body,
                replyToMessageKey = replyToMessageKey,
                replyToSender = replyToSender,
                replyToBody = replyToBody,
                timestamp = now,
                outgoing = true
            )
        )

        val envelope = ChatEnvelope(
            id = envelopeId,
            type = "message",
            roomId = room,
            sender = sender,
            targetDevice = targetDevice,
            message = body,
            replyToMessageId = replyToMessageKey,
            replyToSender = replyToSender,
            replyToBody = replyToBody,
            timestamp = now
        )

        sendEnvelopeWithRetry(envelope)
    }

    suspend fun sendReaction(messageKey: String, emoji: String, targetDevice: String, sender: String) {
        val room = currentRoomId.value
        if (messageKey.isBlank() || emoji.isBlank()) return

        val now = System.currentTimeMillis()
        val envelopeId = UUID.randomUUID().toString()
        val reactionId = "${messageKey}_${sender}"

        markSeen(envelopeId)

        db.reactionDao().upsert(
            ReactionEntity(
                id = reactionId,
                roomId = room,
                messageKey = messageKey,
                sender = sender,
                emoji = emoji,
                timestamp = now
            )
        )

        val envelope = ChatEnvelope(
            id = envelopeId,
            type = "reaction",
            roomId = room,
            sender = sender,
            targetDevice = targetDevice,
            reactionToId = messageKey,
            reactionEmoji = emoji,
            timestamp = now
        )

        sendEnvelopeWithRetry(envelope)
    }

    suspend fun sendCallFrame(frame: CallFrame) {
        for (attempt in 0 until 3) {
            val session = callWsSession
            if (session != null) {
                val sent = runCatching {
                    apiClient.sendCallFrame(session, frame)
                    true
                }.getOrDefault(false)
                if (sent) return
            }
            if (attempt < 2) delay(200)
        }

        runCatching { apiClient.sendCallFrameOnce(frame) }
    }

    suspend fun sendNote(jsonPayload: String, sender: String) {
        val room = currentRoomId.value
        val now = System.currentTimeMillis()
        val noteId = UUID.randomUUID().toString()

        markSeen(noteId)

        db.noteDao().insert(
            NoteEntity(
                id = noteId,
                roomId = room,
                sender = sender,
                json = jsonPayload,
                timestamp = now
            )
        )

        apiClient.postNote(
            NotePayload(
                id = noteId,
                roomId = room,
                sender = sender,
                json = jsonPayload,
                timestamp = now
            )
        )
    }

    suspend fun uploadFiles(uris: List<Uri>, targetDevice: String) {
        uris.forEachIndexed { index, uri ->
            runCatching { uploadFile(uri, targetDevice) }
            if (index < uris.lastIndex) delay(120L)
        }
    }

    suspend fun uploadFile(uri: Uri, targetDevice: String): Boolean {
        val transferId = UUID.randomUUID().toString()
        val fileNameGuess = uri.lastPathSegment ?: "upload"
        val startedAt = System.currentTimeMillis()
        val localPath = if (uri.scheme.equals("file", ignoreCase = true)) uri.path.orEmpty() else ""

        db.transferDao().upsert(
            TransferEntity(
                id = transferId,
                fileId = null,
                fileName = fileNameGuess,
                direction = TransferDirection.OUTGOING,
                status = TransferStatus.QUEUED,
                totalBytes = 0L,
                transferredBytes = 0L,
                speedBytesPerSecond = 0L,
                etaSeconds = 0L,
                updatedAt = startedAt,
                error = null
            )
        )

        var uploadedMeta: com.example.localshare.data.model.FileMetaDto? = null
        var lastError: Throwable? = null

        for (attempt in 0 until 3) {
            val attemptResult = runCatching {
                apiClient.uploadFile(uri, targetDevice = targetDevice) { sent, total ->
                    scope.launch {
                        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(1)
                        val speed = sent / elapsedSec
                        val eta = if (total > 0 && speed > 0) ((total - sent).coerceAtLeast(0L) / speed) else 0L
                        db.transferDao().upsert(
                            TransferEntity(
                                id = transferId,
                                fileId = null,
                                fileName = fileNameGuess,
                                direction = TransferDirection.OUTGOING,
                                status = TransferStatus.IN_PROGRESS,
                                totalBytes = total.coerceAtLeast(0L),
                                transferredBytes = sent,
                                speedBytesPerSecond = speed,
                                etaSeconds = eta,
                                updatedAt = System.currentTimeMillis(),
                                error = null
                            )
                        )
                    }
                }
            }

            if (attemptResult.isSuccess) {
                uploadedMeta = attemptResult.getOrNull()
                break
            }

            lastError = attemptResult.exceptionOrNull()
            if (attempt < 2) delay((attempt + 1) * 700L)
        }

        val uploaded = uploadedMeta
        if (uploaded != null) {
            val resolvedLocalPath = localPath.takeIf { it.isNotBlank() && File(it).exists() }.orEmpty()

            db.fileDao().insert(
                FileEntity(
                    id = uploaded.id,
                    fileName = uploaded.fileName,
                    mimeType = uploaded.mimeType,
                    sizeBytes = uploaded.sizeBytes,
                    storedPath = resolvedLocalPath,
                    owner = uploaded.uploadedBy,
                    targetDevice = uploaded.targetDevice,
                    createdAt = uploaded.uploadedAt
                )
            )

            db.transferDao().upsert(
                TransferEntity(
                    id = transferId,
                    fileId = uploaded.id,
                    fileName = uploaded.fileName,
                    direction = TransferDirection.OUTGOING,
                    status = TransferStatus.COMPLETED,
                    totalBytes = uploaded.sizeBytes,
                    transferredBytes = uploaded.sizeBytes,
                    speedBytesPerSecond = 0L,
                    etaSeconds = 0L,
                    updatedAt = System.currentTimeMillis(),
                    error = null
                )
            )

            if (resolvedLocalPath.isBlank() && isInlineMedia(uploaded.fileName, uploaded.mimeType)) {
                ensureInlineMedia(uploaded.id)
            }

            syncFiles()
            return true
        }

        db.transferDao().upsert(
            TransferEntity(
                id = transferId,
                fileId = null,
                fileName = fileNameGuess,
                direction = TransferDirection.OUTGOING,
                status = TransferStatus.FAILED,
                totalBytes = 0L,
                transferredBytes = 0L,
                speedBytesPerSecond = 0L,
                etaSeconds = 0L,
                updatedAt = System.currentTimeMillis(),
                error = lastError?.message
            )
        )
        return false
    }

    suspend fun downloadFile(fileId: String): Boolean {
        val meta = db.fileDao().getById(fileId) ?: return false
        val transferId = UUID.randomUUID().toString()
        val target = File(File(context.filesDir, "downloads").apply { mkdirs() }, sanitizeFileName(meta.fileName, meta.id))
        val startedAt = System.currentTimeMillis()

        db.transferDao().upsert(
            TransferEntity(
                id = transferId,
                fileId = fileId,
                fileName = meta.fileName,
                direction = TransferDirection.INCOMING,
                status = TransferStatus.QUEUED,
                totalBytes = meta.sizeBytes,
                transferredBytes = 0L,
                speedBytesPerSecond = 0L,
                etaSeconds = 0L,
                updatedAt = System.currentTimeMillis(),
                error = null
            )
        )

        var downloadOk = false
        var lastError: Throwable? = null

        for (attempt in 0 until 3) {
            val result = runCatching {
                apiClient.downloadFile(fileId, target) { read, total ->
                    scope.launch {
                        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(1)
                        val speed = read / elapsedSec
                        val eta = if (total > 0 && speed > 0) ((total - read).coerceAtLeast(0L) / speed) else 0L
                        db.transferDao().upsert(
                            TransferEntity(
                                id = transferId,
                                fileId = fileId,
                                fileName = meta.fileName,
                                direction = TransferDirection.INCOMING,
                                status = TransferStatus.IN_PROGRESS,
                                totalBytes = total.coerceAtLeast(meta.sizeBytes),
                                transferredBytes = read,
                                speedBytesPerSecond = speed,
                                etaSeconds = eta,
                                updatedAt = System.currentTimeMillis(),
                                error = null
                            )
                        )
                    }
                }
            }

            if (result.isSuccess) {
                downloadOk = true
                break
            }

            lastError = result.exceptionOrNull()
            if (attempt < 2) delay((attempt + 1) * 600L)
        }

        if (downloadOk) {
            db.fileDao().insert(meta.copy(storedPath = target.absolutePath))
            db.transferDao().upsert(
                TransferEntity(
                    id = transferId,
                    fileId = fileId,
                    fileName = meta.fileName,
                    direction = TransferDirection.INCOMING,
                    status = TransferStatus.COMPLETED,
                    totalBytes = target.length(),
                    transferredBytes = target.length(),
                    speedBytesPerSecond = 0L,
                    etaSeconds = 0L,
                    updatedAt = System.currentTimeMillis(),
                    error = null
                )
            )
            return true
        }

        db.transferDao().upsert(
            TransferEntity(
                id = transferId,
                fileId = fileId,
                fileName = meta.fileName,
                direction = TransferDirection.INCOMING,
                status = TransferStatus.FAILED,
                totalBytes = meta.sizeBytes,
                transferredBytes = target.length(),
                speedBytesPerSecond = 0L,
                etaSeconds = 0L,
                updatedAt = System.currentTimeMillis(),
                error = lastError?.message
            )
        )
        return false
    }

    suspend fun ensureInlineMedia(fileId: String): String? = withContext(Dispatchers.IO) {
        val meta = db.fileDao().getById(fileId) ?: return@withContext null

        val existingPath = meta.storedPath
        if (existingPath.isNotBlank()) {
            val existing = File(existingPath)
            if (existing.exists() && existing.length() > 0L) {
                return@withContext existing.absolutePath
            }
        }

        val extension = mediaExtension(meta.fileName, meta.mimeType)
        val targetDir = File(context.cacheDir, "inline_media").apply { mkdirs() }
        val target = File(targetDir, if (extension.isBlank()) meta.id else "${meta.id}.$extension")

        val ok = runCatching {
            apiClient.downloadFile(fileId, target) { _, _ -> }
            target.exists() && target.length() > 0L
        }.getOrDefault(false)

        if (!ok) return@withContext null

        db.fileDao().insert(meta.copy(storedPath = target.absolutePath))
        target.absolutePath
    }

    suspend fun saveFileToSaf(fileId: String, destinationUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val entity = db.fileDao().getById(fileId) ?: return@withContext false
        val source = resolveLocalSourceForSave(entity) ?: return@withContext false

        context.contentResolver.openOutputStream(destinationUri, "w")?.use { output ->
            source.inputStream().use { input ->
                input.copyTo(output)
            }
            true
        } ?: false
    }

    suspend fun removePeer(peerId: String): Boolean {
        if (peerId.isBlank()) return false
        val ok = apiClient.removePeer(peerId)
        if (ok) {
            _peers.value = _peers.value.filterNot { it.id == peerId }
        }
        return ok
    }

    fun close() {
        scope.launch {
            teardownRealtimeConnections(clearConnection = true)
        }
        NetworkUtils.clearProcessNetworkBinding(context)
        apiClient.close()
    }

    private fun startWsLoop() {
        wsJob?.cancel()
        wsJob = scope.launch {
            while (isActive) {
                if (_connection.value == null) break
                var removedByHost = false
                var sessionEndedByHost = false

                runCatching {
                    wsSession = apiClient.openChatSession()
                    val session = wsSession ?: return@runCatching
                    for (frame in session.incoming) {
                        if (frame is Frame.Text) {
                            val envelope = runCatching {
                                json.decodeFromString(ChatEnvelope.serializer(), frame.readText())
                            }.getOrNull() ?: continue
                            handleIncomingEnvelope(envelope)
                        }
                    }

                    val closeReason = runCatching { session.closeReason.await() }.getOrNull()
                    if (closeReason?.message?.contains("Removed by host", ignoreCase = true) == true) {
                        removedByHost = true
                    }
                    if (closeReason?.message?.contains("Host ended session", ignoreCase = true) == true) {
                        sessionEndedByHost = true
                    }
                }.onFailure { err ->
                    _peers.value = emptyList()
                    val message = err.message.orEmpty()
                    if (message.contains("Removed by host", ignoreCase = true)) {
                        removedByHost = true
                    } else if (message.contains("Host ended session", ignoreCase = true)) {
                        sessionEndedByHost = true
                    } else {
                        delay(1500)
                    }
                }

                if (removedByHost) {
                    notifications.cancelIncomingCallNotification()
                    _connection.value = null
                    _peers.value = emptyList()
                    _removedByHostEvents.tryEmit(Unit)
                    break
                }

                if (sessionEndedByHost) {
                    notifications.cancelIncomingCallNotification()
                    _connection.value = null
                    _peers.value = emptyList()
                    _sessionEndedEvents.tryEmit(Unit)
                    break
                }

                if (_connection.value == null) break
                delay(1200)
            }
        }
    }

    private fun startCallWsLoop() {
        callWsJob?.cancel()
        callWsJob = scope.launch {
            while (isActive) {
                if (_connection.value == null) break
                runCatching {
                    callWsSession = apiClient.openCallSession()
                    val session = callWsSession ?: return@runCatching
                    for (frame in session.incoming) {
                        if (frame is Frame.Text) {
                            val callFrame = runCatching {
                                json.decodeFromString(CallFrame.serializer(), frame.readText())
                            }.getOrNull() ?: continue

                            val isForMe = callFrame.targetDevice.isBlank() || callFrame.targetDevice == selfDeviceName
                            if (callFrame.sender != selfDeviceName && isForMe) {
                                when (callFrame.type) {
                                    "ring" -> {
                                        if (!AppVisibilityTracker.isAppInForeground()) {
                                            notifications.notifyIncomingCall(
                                                caller = callFrame.sender,
                                                callId = callFrame.callId,
                                                roomId = currentRoomId.value
                                            )
                                        }
                                    }
                                    "accept", "reject", "end" -> notifications.cancelIncomingCallNotification()
                                }
                                _incomingCallFrames.tryEmit(callFrame)
                            }
                        }
                    }
                }.onFailure {
                    delay(900)
                }

                if (_connection.value == null) break
                delay(600)
            }
        }
    }

    private fun startPeersPolling() {
        peersPollingJob?.cancel()
        peersPollingJob = scope.launch {
            while (isActive) {
                if (!hostState.value.isHosting) {
                    runCatching {
                        _peers.value = apiClient.getPeers()
                    }
                }
                delay(2000)
            }
        }
    }

    private fun startMessagesPolling() {
        messagesPollingJob?.cancel()
        messagesPollingJob = scope.launch {
            while (isActive) {
                runCatching {
                    val updates = apiClient.getMessages(lastMessageSyncTs)
                    updates.forEach { envelope ->
                        lastMessageSyncTs = maxOf(lastMessageSyncTs, envelope.timestamp)
                        handleIncomingEnvelope(envelope)
                    }
                }

                delay(1500)
            }
        }
    }

    private suspend fun sendEnvelopeWithRetry(envelope: ChatEnvelope) {
        for (attempt in 0 until 3) {
            val session = wsSession
            if (session != null) {
                val success = runCatching {
                    apiClient.sendChatEnvelope(session, envelope)
                    true
                }.getOrDefault(false)
                if (success) return
            }
            if (attempt < 2) delay(400)
        }

        runCatching { apiClient.postMessage(envelope) }
    }

    private suspend fun handleIncomingEnvelope(envelope: ChatEnvelope) {
        when (envelope.type) {
            "message" -> {
                if (wasSeen(envelope.id)) return
                markSeen(envelope.id)
                val outgoing = envelope.sender == selfDeviceName
                db.messageDao().insert(
                    MessageEntity(
                        dedupeKey = envelope.id,
                        roomId = envelope.roomId,
                        sender = envelope.sender,
                        receiver = envelope.targetDevice,
                        body = envelope.message,
                        replyToMessageKey = envelope.replyToMessageId,
                        replyToSender = envelope.replyToSender,
                        replyToBody = envelope.replyToBody,
                        timestamp = envelope.timestamp,
                        outgoing = outgoing
                    )
                )
                if (!outgoing && envelope.message.isNotBlank()) {
                    notifications.notifyIncomingMessage(
                        sender = envelope.sender,
                        message = envelope.message,
                        roomId = envelope.roomId,
                        targetDevice = envelope.sender
                    )
                }
            }

            "note" -> {
                if (wasSeen(envelope.id)) return
                markSeen(envelope.id)
                db.noteDao().insert(
                    NoteEntity(
                        id = envelope.id,
                        roomId = envelope.roomId,
                        sender = envelope.sender,
                        json = envelope.noteJson,
                        timestamp = envelope.timestamp
                    )
                )
            }

            "reaction" -> {
                if (wasSeen(envelope.id)) return
                markSeen(envelope.id)
                if (envelope.reactionToId.isBlank() || envelope.reactionEmoji.isBlank()) return
                val reactionId = "${envelope.reactionToId}_${envelope.sender}"
                db.reactionDao().upsert(
                    ReactionEntity(
                        id = reactionId,
                        roomId = envelope.roomId,
                        messageKey = envelope.reactionToId,
                        sender = envelope.sender,
                        emoji = envelope.reactionEmoji,
                        timestamp = envelope.timestamp
                    )
                )
            }

            "file" -> {
                syncFiles()

                if (envelope.fileId.isNotBlank()) {
                    val fresh = db.fileDao().getById(envelope.fileId)
                    if (fresh != null && isInlineMedia(fresh.fileName, fresh.mimeType)) {
                        ensureInlineMedia(fresh.id)
                    }
                }

                val outgoing = envelope.sender == selfDeviceName
                if (!outgoing && envelope.fileName.isNotBlank()) {
                    val label = when {
                        isAudioFile(envelope.fileName, envelope.fileMimeType) -> "Voice message"
                        isImageFile(envelope.fileName, envelope.fileMimeType) -> "Photo"
                        else -> envelope.fileName
                    }
                    notifications.notifyIncomingFile(
                        sender = envelope.sender,
                        fileName = label,
                        roomId = envelope.roomId
                    )
                }
            }
        }
    }

    private suspend fun syncNotes() {
        runCatching {
            apiClient.getNotes().forEach { note ->
                db.noteDao().insert(
                    NoteEntity(
                        id = note.id,
                        roomId = note.roomId,
                        sender = note.sender,
                        json = note.json,
                        timestamp = note.timestamp
                    )
                )
            }
        }
    }

    private suspend fun syncFiles() {
        runCatching {
            apiClient.getFiles().forEach { remote ->
                val existing = db.fileDao().getById(remote.id)
                db.fileDao().insert(
                    FileEntity(
                        id = remote.id,
                        fileName = remote.fileName,
                        mimeType = remote.mimeType,
                        sizeBytes = remote.sizeBytes,
                        storedPath = existing?.storedPath.orEmpty(),
                        owner = remote.uploadedBy,
                        targetDevice = remote.targetDevice,
                        createdAt = remote.uploadedAt
                    )
                )
            }
        }
    }

    private suspend fun exportSessionCopy(): String? = withContext(Dispatchers.IO) {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val root = context.getExternalFilesDir("session_exports") ?: File(context.filesDir, "session_exports")
        val exportDir = File(root, "session_$timestamp").apply { mkdirs() }

        val messageFile = File(exportDir, "messages.txt")
        val messages = db.messageDao().getAll()
        messageFile.bufferedWriter().use { writer ->
            messages.forEach { msg ->
                val dir = if (msg.outgoing) "OUT" else "IN"
                writer.appendLine("[$dir] ${Date(msg.timestamp)} | ${msg.sender} -> ${msg.receiver.ifBlank { "ALL" }}")
                writer.appendLine(msg.body)
                writer.appendLine("---")
            }
        }

        val fileSummary = File(exportDir, "files.txt")
        val filesDir = File(exportDir, "files").apply { mkdirs() }
        val fileEntities = db.fileDao().getAll()

        fileSummary.bufferedWriter().use { writer ->
            fileEntities.forEach { f ->
                writer.appendLine("${f.fileName} | owner=${f.owner} | target=${f.targetDevice.ifBlank { "ALL" }} | size=${f.sizeBytes}")
                if (f.storedPath.isNotBlank()) {
                    val src = File(f.storedPath)
                    if (src.exists()) {
                        val dst = File(filesDir, f.fileName)
                        runCatching { src.copyTo(dst, overwrite = true) }
                    }
                }
            }
        }

        exportDir.absolutePath
    }

    private suspend fun teardownRealtimeConnections(clearConnection: Boolean) {
        wsJob?.cancel()
        peersPollingJob?.cancel()
        messagesPollingJob?.cancel()
        callWsJob?.cancel()

        runCatching { wsSession?.close() }
        runCatching { callWsSession?.close() }

        wsSession = null
        callWsSession = null
        notifications.cancelIncomingCallNotification()

        if (clearConnection) {
            _connection.value = null
            _peers.value = emptyList()
        }
    }

    private suspend fun clearSessionDataInternal() {
        withContext(Dispatchers.IO) {
            db.messageDao().clearAll()
            db.noteDao().clearAll()
            db.reactionDao().clearAll()
            db.transferDao().clearAll()
            db.fileDao().clearAll()
        }

        deleteDir(File(context.filesDir, "shared_files"))
        deleteDir(File(context.filesDir, "downloads"))
        deleteDir(File(context.cacheDir, "ptt_audio"))
        deleteDir(File(context.cacheDir, "inline_media"))

        seenEnvelopeIds.clear()
    }

    private fun deleteDir(dir: File) {
        if (!dir.exists()) return
        runCatching {
            dir.walkBottomUp().forEach { f ->
                if (f.exists()) f.delete()
            }
        }
    }


    private fun sanitizeFileName(fileName: String, fallbackId: String): String {
        val cleaned = fileName
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.')
            .ifBlank { "file_$fallbackId" }
        return cleaned.take(120)
    }

    private fun mediaExtension(fileName: String, mimeType: String): String {
        val extFromName = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (extFromName.isNotBlank()) return extFromName

        val extFromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        if (!extFromMime.isNullOrBlank()) return extFromMime.lowercase(Locale.US)

        return "bin"
    }

    private suspend fun resolveLocalSourceForSave(entity: FileEntity): File? {
        val existing = entity.storedPath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (existing != null && existing.exists() && existing.length() > 0L) {
            return existing
        }

        val extension = mediaExtension(entity.fileName, entity.mimeType)
        val cacheDir = File(context.cacheDir, "saf_exports").apply { mkdirs() }
        val downloaded = File(
            cacheDir,
            if (extension.isBlank()) entity.id else "${entity.id}.$extension"
        )

        val ok = runCatching {
            apiClient.downloadFile(entity.id, downloaded) { _, _ -> }
            downloaded.exists() && downloaded.length() > 0L
        }.getOrDefault(false)
        if (!ok) return null

        db.fileDao().insert(entity.copy(storedPath = downloaded.absolutePath))
        return downloaded
    }

    private fun isInlineMedia(fileName: String, mimeType: String): Boolean {
        return isImageFile(fileName, mimeType) || isAudioFile(fileName, mimeType)
    }

    private fun isImageFile(fileName: String, mimeType: String): Boolean {
        if (mimeType.startsWith("image/", ignoreCase = true)) return true
        val lower = fileName.lowercase(Locale.US)
        return lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".gif")
    }

    private fun isAudioFile(fileName: String, mimeType: String): Boolean {
        if (mimeType.startsWith("audio/", ignoreCase = true)) return true
        val lower = fileName.lowercase(Locale.US)
        return lower.endsWith(".m4a") ||
            lower.endsWith(".aac") ||
            lower.endsWith(".3gp") ||
            lower.endsWith(".wav") ||
            lower.endsWith(".mp3")
    }

    private fun wasSeen(id: String): Boolean = seenEnvelopeIds.contains(id)

    private fun markSeen(id: String) {
        seenEnvelopeIds += id
        if (seenEnvelopeIds.size > 400) {
            val first = seenEnvelopeIds.firstOrNull()
            if (first != null) seenEnvelopeIds.remove(first)
        }
    }
}



