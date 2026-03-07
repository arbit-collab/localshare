package com.example.localshare.data.network

import android.content.Context
import com.example.localshare.data.db.AppDatabase
import com.example.localshare.data.db.FileEntity
import com.example.localshare.data.db.NoteEntity
import com.example.localshare.data.model.CallFrame
import com.example.localshare.data.model.ChatEnvelope
import com.example.localshare.data.model.FileMetaDto
import com.example.localshare.data.model.JoinCheckDto
import com.example.localshare.data.model.NotePayload
import com.example.localshare.data.model.PeerDto
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.http.content.streamProvider
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.net.URLDecoder
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalServer(
    private val context: Context,
    private val db: AppDatabase
) {
    private var engine: ApplicationEngine? = null
    private val json = Json { ignoreUnknownKeys = true }

    private val sockets = ConcurrentHashMap<String, SocketPeer>()
    private val socketMutex = Mutex()

    private val callSockets = ConcurrentHashMap<String, SocketPeer>()
    private val callSocketMutex = Mutex()

    private var pairingToken: String = ""
    private var hostDeviceName: String = ""
    private var maxJoinPeers: Int = 8

    private val messageMutex = Mutex()
    private val recentMessages = ArrayDeque<ChatEnvelope>()
    private val maxRecentMessages = 800

    private val _peers = MutableStateFlow<List<PeerDto>>(emptyList())
    val peers: StateFlow<List<PeerDto>> = _peers.asStateFlow()

    private val filesDir by lazy {
        File(context.filesDir, "shared_files").apply { mkdirs() }
    }

    suspend fun start(port: Int, token: String, hostDeviceName: String, maxPeers: Int) {
        if (engine != null) return
        pairingToken = token
        this.hostDeviceName = hostDeviceName
        maxJoinPeers = maxPeers.coerceIn(1, 100)

        engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
            configureServer()
        }.start(wait = false)
    }

    fun stop() {
        runBlocking {
            socketMutex.withLock {
                sockets.values.forEach { peer ->
                    runCatching {
                        peer.session.close(CloseReason(CloseReason.Codes.NORMAL, "Host ended session"))
                    }
                }
                sockets.clear()
            }

            callSocketMutex.withLock {
                callSockets.values.forEach { peer ->
                    runCatching {
                        peer.session.close(CloseReason(CloseReason.Codes.NORMAL, "Host ended session"))
                    }
                }
                callSockets.clear()
            }
        }

        engine?.stop(500, 1500)
        engine = null
        recentMessages.clear()
        _peers.value = emptyList()
    }

    private fun Application.configureServer() {
        install(ContentNegotiation) { json(json) }
        install(WebSockets)

                routing {
            get("/") {
                call.respondRedirect("/web")
            }

            get("/web") {
                call.respondWebAsset("index.html", ContentType.Text.Html)
            }

            get("/web/{path...}") {
                val rawPath = call.parameters.getAll("path")
                    ?.joinToString("/")
                    ?.trim()
                    .orEmpty()
                val filePath = rawPath.ifBlank { "index.html" }
                if (filePath.contains("..")) {
                    call.respond(HttpStatusCode.BadRequest, "Invalid path")
                    return@get
                }

                val contentType = when (filePath.substringAfterLast('.', "").lowercase()) {
                    "js" -> ContentType.Application.JavaScript
                    "css" -> ContentType.Text.CSS
                    "json" -> ContentType.Application.Json
                    "html" -> ContentType.Text.Html
                    "png" -> ContentType.Image.PNG
                    "jpg", "jpeg" -> ContentType.Image.JPEG
                    "svg" -> ContentType.Image.SVG
                    else -> ContentType.Application.OctetStream
                }
                call.respondWebAsset(filePath, contentType)
            }

            get("/health") {
                call.respond(mapOf("ok" to true))
            }

            get("/join-check") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }

                pruneClosedChatPeers()
                val deviceName = call.request.queryParameters["device"].orEmpty().trim().ifBlank { "Peer" }
                val allowed = canAcceptJoin(deviceName)
                val reason = if (allowed) "" else joinDeniedReason()
                call.respond(
                    JoinCheckDto(
                        allowed = allowed,
                        reason = reason,
                        currentPeers = activeJoinerNames().size,
                        maxPeers = maxJoinPeers
                    )
                )
            }

            get("/peers") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }
                pruneClosedChatPeers()
                call.respond(_peers.value)
            }

            post("/peers/{id}/remove") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@post
                }

                val requester = call.request.header("X-DEVICE-NAME").orEmpty()
                if (requester != hostDeviceName) {
                    call.respond(HttpStatusCode.Forbidden, "Only host can remove peers")
                    return@post
                }

                val id = call.parameters["id"].orEmpty()
                if (id.isBlank()) {
                    call.respond(HttpStatusCode.BadRequest, "Missing peer id")
                    return@post
                }

                val removed = removePeerById(id)
                call.respond(mapOf("ok" to removed))
            }

            get("/messages") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }

                val requester = call.request.header("X-DEVICE-NAME").orEmpty()
                val since = call.request.queryParameters["since"]?.toLongOrNull() ?: 0L

                val updates = messageMutex.withLock {
                    recentMessages
                        .filter { it.timestamp > since }
                        .filter {
                            it.targetDevice.isBlank() ||
                                it.sender == requester ||
                                it.targetDevice == requester
                        }
                }

                call.respond(updates)
            }

            get("/files") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }

                val requester = call.request.header("X-DEVICE-NAME").orEmpty()
                val all = db.fileDao().getAll()
                    .filter { it.targetDevice.isBlank() || it.owner == requester || it.targetDevice == requester }
                    .map {
                        FileMetaDto(
                            id = it.id,
                            fileName = it.fileName,
                            mimeType = it.mimeType,
                            sizeBytes = it.sizeBytes,
                            uploadedBy = it.owner,
                            targetDevice = it.targetDevice,
                            uploadedAt = it.createdAt
                        )
                    }
                call.respond(all)
            }

            get("/files/{id}") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }

                val requester = call.request.header("X-DEVICE-NAME").orEmpty()
                val id = call.parameters["id"].orEmpty()
                val item = db.fileDao().getById(id)
                if (item == null) {
                    call.respond(HttpStatusCode.NotFound, "Not found")
                    return@get
                }

                val allowed = item.targetDevice.isBlank() || item.owner == requester || item.targetDevice == requester
                if (!allowed) {
                    call.respond(HttpStatusCode.Forbidden, "Not allowed")
                    return@get
                }

                val file = File(item.storedPath)
                if (!file.exists()) {
                    call.respond(HttpStatusCode.NotFound, "Not found")
                    return@get
                }

                call.response.header(
                    HttpHeaders.ContentDisposition,
                    "attachment; filename=\"${item.fileName}\""
                )
                call.respondFile(file)
            }

            post("/upload") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@post
                }

                val multipart = call.receiveMultipart()
                var uploadedBy = call.request.header("X-DEVICE-NAME") ?: "Unknown"
                var targetDevice = ""
                var targetEntity: FileEntity? = null

                multipart.forEachPart { part ->
                    when (part) {
                        is PartData.FormItem -> {
                            if (part.name == "sender" && part.value.isNotBlank()) uploadedBy = part.value
                            if (part.name == "target") targetDevice = part.value
                        }

                        is PartData.FileItem -> {
                            val fileId = UUID.randomUUID().toString()
                            val originalName = part.originalFileName ?: "file_$fileId"
                            val extension = originalName.substringAfterLast('.', "")
                            val storedFile = File(
                                filesDir,
                                if (extension.isBlank()) fileId else "$fileId.$extension"
                            )

                            part.streamProvider().use { input ->
                                storedFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }

                            targetEntity = FileEntity(
                                id = fileId,
                                fileName = originalName,
                                mimeType = part.contentType?.toString() ?: "application/octet-stream",
                                sizeBytes = storedFile.length(),
                                storedPath = storedFile.absolutePath,
                                owner = uploadedBy,
                                targetDevice = targetDevice,
                                createdAt = System.currentTimeMillis()
                            )
                        }

                        else -> Unit
                    }
                    part.dispose()
                }

                val entity = targetEntity
                if (entity == null) {
                    call.respond(HttpStatusCode.BadRequest, "No file part")
                    return@post
                }

                db.fileDao().insert(entity)

                broadcastChat(
                    ChatEnvelope(
                        id = "file_${entity.id}",
                        type = "file",
                        roomId = "main",
                        sender = entity.owner,
                        targetDevice = entity.targetDevice,
                        fileId = entity.id,
                        fileName = entity.fileName,
                        fileMimeType = entity.mimeType,
                        fileSizeBytes = entity.sizeBytes,
                        timestamp = entity.createdAt
                    )
                )

                call.respond(
                    FileMetaDto(
                        id = entity.id,
                        fileName = entity.fileName,
                        mimeType = entity.mimeType,
                        sizeBytes = entity.sizeBytes,
                        uploadedBy = entity.owner,
                        targetDevice = entity.targetDevice,
                        uploadedAt = entity.createdAt
                    )
                )
            }

            post("/messages") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@post
                }

                val envelope = runCatching { call.receive<ChatEnvelope>() }.getOrNull()
                if (envelope == null || (envelope.type != "message" && envelope.type != "reaction")) {
                    call.respond(HttpStatusCode.BadRequest, "Invalid message payload")
                    return@post
                }

                enqueueRecentMessage(envelope)
                broadcastChat(envelope)
                call.respond(HttpStatusCode.Accepted, mapOf("ok" to true))
            }

            get("/notes") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@get
                }

                val notes = db.noteDao().getAll().map {
                    NotePayload(
                        id = it.id,
                        roomId = it.roomId,
                        sender = it.sender,
                        json = it.json,
                        timestamp = it.timestamp
                    )
                }
                call.respond(notes)
            }

            post("/notes") {
                if (!call.isAuthorized(pairingToken)) {
                    call.respond(HttpStatusCode.Unauthorized, "Invalid token")
                    return@post
                }

                val note = call.receive<NotePayload>()
                db.noteDao().insert(
                    NoteEntity(
                        id = note.id,
                        roomId = note.roomId,
                        sender = note.sender,
                        json = note.json,
                        timestamp = note.timestamp
                    )
                )

                broadcastChat(
                    ChatEnvelope(
                        id = note.id,
                        type = "note",
                        roomId = note.roomId,
                        sender = note.sender,
                        noteJson = note.json,
                        timestamp = note.timestamp
                    )
                )

                call.respond(HttpStatusCode.Created, mapOf("ok" to true))
            }

            webSocket("/ws/chat") {
                val token = call.request.queryParameters["token"].orEmpty()
                if (token != pairingToken) {
                    close()
                    return@webSocket
                }

                val deviceName = URLDecoder.decode(
                    call.request.queryParameters["device"].orEmpty().ifBlank { "Peer" },
                    Charsets.UTF_8.name()
                )

                if (!canAcceptJoin(deviceName)) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, joinDeniedReason()))
                    return@webSocket
                }

                val sessionId = UUID.randomUUID().toString()
                registerChatPeer(sessionId, deviceName, this)

                try {
                    incoming.consumeEach { frame ->
                        if (frame is Frame.Text) {
                            val envelope = runCatching {
                                json.decodeFromString<ChatEnvelope>(frame.readText())
                            }.getOrNull() ?: return@consumeEach

                            if (envelope.type == "message" || envelope.type == "reaction") {
                                enqueueRecentMessage(envelope)
                            }
                            broadcastChat(envelope)
                        }
                    }
                } finally {
                    unregisterChatPeer(sessionId)
                }
            }

            webSocket("/ws/call") {
                val token = call.request.queryParameters["token"].orEmpty()
                if (token != pairingToken) {
                    close()
                    return@webSocket
                }

                val deviceName = URLDecoder.decode(
                    call.request.queryParameters["device"].orEmpty().ifBlank { "Peer" },
                    Charsets.UTF_8.name()
                )

                val sessionId = UUID.randomUUID().toString()
                registerCallPeer(sessionId, deviceName, this)

                try {
                    incoming.consumeEach { frame ->
                        if (frame is Frame.Text) {
                            val callFrame = runCatching {
                                json.decodeFromString<CallFrame>(frame.readText())
                            }.getOrNull() ?: return@consumeEach

                            broadcastCall(callFrame, senderDevice = deviceName)
                        }
                    }
                } finally {
                    unregisterCallPeer(sessionId)
                }
            }
        }
    }

        private suspend fun io.ktor.server.application.ApplicationCall.respondWebAsset(
        relativePath: String,
        contentType: ContentType
    ) {
        val fullPath = "web/$relativePath"
        val bytes = try {
            context.assets.open(fullPath).use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            respond(HttpStatusCode.NotFound, "Not found")
            return
        }
        respondBytes(bytes = bytes, contentType = contentType)
    }

    private fun io.ktor.server.application.ApplicationCall.isAuthorized(expectedToken: String): Boolean {
        val headerToken = request.header("X-PAIR-TOKEN").orEmpty()
        return headerToken == expectedToken
    }

    private suspend fun registerChatPeer(id: String, deviceName: String, session: WebSocketSession) {
        socketMutex.withLock {
            val duplicateIds = sockets.values
                .filter { it.deviceName == deviceName && deviceName != hostDeviceName }
                .map { it.id }

            duplicateIds.forEach { duplicateId ->
                val stale = sockets.remove(duplicateId)
                if (stale != null) runCatching { stale.session.close() }
            }

            sockets[id] = SocketPeer(
                id = id,
                deviceName = deviceName,
                connectedAt = System.currentTimeMillis(),
                session = session
            )
            _peers.value = sockets.values.map {
                PeerDto(it.id, it.deviceName, it.connectedAt)
            }
        }
    }

    private suspend fun unregisterChatPeer(id: String) {
        socketMutex.withLock {
            sockets.remove(id)
            _peers.value = sockets.values.map {
                PeerDto(it.id, it.deviceName, it.connectedAt)
            }
        }
    }

    private suspend fun registerCallPeer(id: String, deviceName: String, session: WebSocketSession) {
        callSocketMutex.withLock {
            val duplicateIds = callSockets.values
                .filter { it.deviceName == deviceName && deviceName != hostDeviceName }
                .map { it.id }

            duplicateIds.forEach { duplicateId ->
                val stale = callSockets.remove(duplicateId)
                if (stale != null) runCatching { stale.session.close() }
            }

            callSockets[id] = SocketPeer(
                id = id,
                deviceName = deviceName,
                connectedAt = System.currentTimeMillis(),
                session = session
            )
        }
    }

    private suspend fun unregisterCallPeer(id: String) {
        callSocketMutex.withLock {
            callSockets.remove(id)
        }
    }

    private suspend fun removePeerById(peerId: String): Boolean {
        val removedPeer = socketMutex.withLock {
            val removed = sockets.remove(peerId)
            _peers.value = sockets.values.map { PeerDto(it.id, it.deviceName, it.connectedAt) }
            removed
        } ?: return false

        runCatching { removedPeer.session.close(CloseReason(CloseReason.Codes.NORMAL, "Removed by host")) }

        callSocketMutex.withLock {
            val toRemove = callSockets.values
                .filter { it.deviceName == removedPeer.deviceName }
                .map { it.id }
            toRemove.forEach { callId ->
                val callPeer = callSockets.remove(callId)
                if (callPeer != null) {
                    runCatching {
                        callPeer.session.close(CloseReason(CloseReason.Codes.NORMAL, "Removed by host"))
                    }
                }
            }
        }

        return true
    }

    private suspend fun broadcastChat(envelope: ChatEnvelope) {
        val payload = json.encodeToString(envelope)
        socketMutex.withLock {
            val iterator = sockets.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val peer = entry.value

                val canReceive = envelope.targetDevice.isBlank() ||
                    peer.deviceName == envelope.targetDevice ||
                    peer.deviceName == envelope.sender

                if (!canReceive) continue

                runCatching {
                    peer.session.send(Frame.Text(payload))
                }.onFailure {
                    iterator.remove()
                }
            }
            _peers.value = sockets.values.map {
                PeerDto(it.id, it.deviceName, it.connectedAt)
            }
        }
    }

    private suspend fun broadcastCall(frame: CallFrame, senderDevice: String) {
        val payload = json.encodeToString(frame)
        callSocketMutex.withLock {
            val iterator = callSockets.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val peer = entry.value

                val isTargeted = frame.targetDevice.isBlank() || peer.deviceName == frame.targetDevice
                val canReceive = peer.deviceName != senderDevice && isTargeted
                if (!canReceive) continue

                runCatching {
                    peer.session.send(Frame.Text(payload))
                }.onFailure {
                    iterator.remove()
                }
            }
        }
    }

    private suspend fun enqueueRecentMessage(envelope: ChatEnvelope) {
        messageMutex.withLock {
            recentMessages.removeAll { it.id == envelope.id }
            recentMessages.addLast(envelope)
            while (recentMessages.size > maxRecentMessages) {
                recentMessages.removeFirst()
            }
        }
    }

    private fun canAcceptJoin(deviceName: String): Boolean {
        pruneClosedChatPeers()
        if (deviceName == hostDeviceName) return true
        val activeJoiners = activeJoinerNames()
        if (activeJoiners.contains(deviceName)) return true
        return activeJoiners.size < maxJoinPeers
    }

    private fun activeJoinerNames(): Set<String> {
        pruneClosedChatPeers()
        return sockets.values
            .map { it.deviceName }
            .filter { it.isNotBlank() && it != hostDeviceName }
            .toSet()
    }

    private fun pruneClosedChatPeers() {
        val removed = sockets.entries.removeIf { (_, peer) -> peer.session.outgoing.isClosedForSend }
        if (removed) {
            _peers.value = sockets.values.map { PeerDto(it.id, it.deviceName, it.connectedAt) }
        }
    }

    private fun joinDeniedReason(): String {
        return "Host is full ($maxJoinPeers max participants)."
    }

    private data class SocketPeer(
        val id: String,
        val deviceName: String,
        val connectedAt: Long,
        val session: WebSocketSession
    )
}
















