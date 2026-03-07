package com.example.localshare.data.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.localshare.data.model.CallFrame
import com.example.localshare.data.model.ChatEnvelope
import com.example.localshare.data.model.FileMetaDto
import com.example.localshare.data.model.JoinCheckDto
import com.example.localshare.data.model.NotePayload
import com.example.localshare.data.model.PairingInfo
import com.example.localshare.data.model.PeerDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.net.URLConnection

class LocalApiClient(
    private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient {
        install(ContentNegotiation) { json(json) }
        install(WebSockets)
        install(HttpTimeout) {
            requestTimeoutMillis = 300_000
            connectTimeoutMillis = 4_000
            socketTimeoutMillis = 300_000
        }
        install(Logging) { level = LogLevel.INFO }
    }

    private var pairingInfo: PairingInfo? = null
    private var deviceName: String = NetworkUtils.deviceName()
    private val maxUploadBytes = 64L * 1024L * 1024L

    fun configure(baseUrl: String, token: String, name: String) {
        pairingInfo = PairingInfo(baseUrl = baseUrl.removeSuffix("/"), token = token)
        deviceName = name
    }

    suspend fun checkJoinAllowed(name: String): JoinCheckDto {
        val conn = requireConnection()
        return client.get {
            url("${conn.baseUrl}/join-check")
            parameter("device", name)
            header("X-PAIR-TOKEN", conn.token)
        }.body()
    }

    suspend fun getPeers(): List<PeerDto> {
        val conn = requireConnection()
        return client.get {
            url("${conn.baseUrl}/peers")
            header("X-PAIR-TOKEN", conn.token)
        }.body()
    }

    suspend fun removePeer(peerId: String): Boolean {
        val conn = requireConnection()
        return runCatching {
            val response = client.post {
                url("${conn.baseUrl}/peers/$peerId/remove")
                header("X-PAIR-TOKEN", conn.token)
                header("X-DEVICE-NAME", deviceName)
            }.body<Map<String, Boolean>>()
            response["ok"] == true
        }.getOrDefault(false)
    }

    suspend fun getMessages(since: Long): List<ChatEnvelope> {
        val conn = requireConnection()
        return client.get {
            url("${conn.baseUrl}/messages")
            parameter("since", since)
            header("X-PAIR-TOKEN", conn.token)
            header("X-DEVICE-NAME", deviceName)
        }.body()
    }

    suspend fun getFiles(): List<FileMetaDto> {
        val conn = requireConnection()
        return client.get {
            url("${conn.baseUrl}/files")
            header("X-PAIR-TOKEN", conn.token)
            header("X-DEVICE-NAME", deviceName)
        }.body()
    }

    suspend fun uploadFile(
        uri: Uri,
        targetDevice: String,
        onProgress: (sent: Long, total: Long) -> Unit
    ): FileMetaDto {
        val conn = requireConnection()
        val fileName = queryDisplayName(uri)
        val size = querySize(uri)
        val mimeType = queryMimeType(uri, fileName)

        if (size != null && size > maxUploadBytes) {
            error("File too large. Max supported is 64 MB")
        }

        onProgress(0L, size ?: -1L)

        val bytes = withContext(Dispatchers.IO) {
            readUriBytesWithLimit(uri, maxUploadBytes)
        }

        val result: FileMetaDto = client.post("${conn.baseUrl}/upload") {
            header("X-PAIR-TOKEN", conn.token)
            header("X-DEVICE-NAME", deviceName)

            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("sender", deviceName)
                        append("target", targetDevice)
                        append(
                            key = "file",
                            value = bytes,
                            headers = Headers.build {
                                append(
                                    HttpHeaders.ContentDisposition,
                                    "form-data; name=\"file\"; filename=\"$fileName\""
                                )
                                append(HttpHeaders.ContentType, mimeType)
                            }
                        )
                    }
                )
            )
        }.body()

        onProgress(result.sizeBytes, result.sizeBytes)
        return result
    }

    suspend fun downloadFile(
        fileId: String,
        target: File,
        onProgress: (received: Long, total: Long) -> Unit
    ) {
        val conn = requireConnection()
        target.parentFile?.mkdirs()

        var retriedFresh = false
        while (true) {
            val existing = if (target.exists()) target.length() else 0L
            val statement: HttpStatement = client.prepareGet("${conn.baseUrl}/files/$fileId") {
                header("X-PAIR-TOKEN", conn.token)
                header("X-DEVICE-NAME", deviceName)
                if (existing > 0) header(HttpHeaders.Range, "bytes=$existing-")
            }

            var retryFromScratch = false

            statement.execute { response ->
                if (response.status == HttpStatusCode.RequestedRangeNotSatisfiable && existing > 0L) {
                    retryFromScratch = true
                    return@execute
                }

                if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.PartialContent) {
                    error("Download failed: ${response.status}")
                }

                val isPartial = response.status == HttpStatusCode.PartialContent
                val append = isPartial && existing > 0
                val baseReceived = if (append) existing else 0L
                val headerLen = response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L
                val total = when {
                    headerLen <= 0L -> -1L
                    append -> headerLen + existing
                    else -> headerLen
                }

                val channel = response.bodyAsChannel()
                var received = baseReceived
                FileOutputStream(target, append).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read == -1) break
                        if (read == 0) continue

                        output.write(buffer, 0, read)
                        received += read
                        onProgress(received, total)
                    }
                }

                if (total > 0L && received < total) {
                    error("Download interrupted before completion")
                }
            }

            if (!retryFromScratch) break
            if (retriedFresh) error("Download failed: invalid range state")
            retriedFresh = true
            runCatching { if (target.exists()) target.delete() }
        }
    }

    suspend fun postMessage(envelope: ChatEnvelope) {
        val conn = requireConnection()
        client.post {
            url("${conn.baseUrl}/messages")
            header("X-PAIR-TOKEN", conn.token)
            header("X-DEVICE-NAME", deviceName)
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(envelope)
        }
    }

    suspend fun postNote(notePayload: NotePayload) {
        val conn = requireConnection()
        client.post {
            url("${conn.baseUrl}/notes")
            header("X-PAIR-TOKEN", conn.token)
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody(notePayload)
        }
    }

    suspend fun getNotes(): List<NotePayload> {
        val conn = requireConnection()
        return client.get {
            url("${conn.baseUrl}/notes")
            header("X-PAIR-TOKEN", conn.token)
        }.body()
    }

    suspend fun openChatSession(): DefaultClientWebSocketSession {
        val conn = requireConnection()
        val wsUrl = conn.baseUrl.replace("http://", "ws://").replace("https://", "wss://")
        val encodedName = URLEncoder.encode(deviceName, Charsets.UTF_8.name())
        return client.webSocketSession("$wsUrl/ws/chat?token=${conn.token}&device=$encodedName")
    }

    suspend fun openCallSession(): DefaultClientWebSocketSession {
        val conn = requireConnection()
        val wsUrl = conn.baseUrl.replace("http://", "ws://").replace("https://", "wss://")
        val encodedName = URLEncoder.encode(deviceName, Charsets.UTF_8.name())
        return client.webSocketSession("$wsUrl/ws/call?token=${conn.token}&device=$encodedName")
    }

    suspend fun sendChatEnvelope(session: DefaultClientWebSocketSession, envelope: ChatEnvelope) {
        val payload = json.encodeToString(envelope)
        session.send(Frame.Text(payload))
    }

    suspend fun sendCallFrame(session: DefaultClientWebSocketSession, frame: CallFrame) {
        val payload = json.encodeToString(frame)
        session.send(Frame.Text(payload))
    }

    suspend fun sendCallFrameOnce(frame: CallFrame) {
        val session = openCallSession()
        try {
            sendCallFrame(session, frame)
        } finally {
            runCatching { session.close() }
        }
    }

    fun close() {
        client.close()
    }

    private fun readUriBytesWithLimit(uri: Uri, maxBytes: Long): ByteArray {
        val input = if (uri.scheme.equals("file", ignoreCase = true)) {
            val local = uri.path?.let { File(it) }
            local?.takeIf { it.exists() }?.inputStream() ?: error("Unable to open selected file")
        } else {
            context.contentResolver.openInputStream(uri) ?: error("Unable to open selected file")
        }

        input.use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val out = java.io.ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = stream.read(buffer)
                if (read == -1) break
                if (read == 0) continue
                total += read
                if (total > maxBytes) {
                    error("File too large. Max supported is 64 MB")
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val local = uri.path?.let { File(it) }
            if (local != null && local.exists()) return local.name
        }

        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx) ?: "shared_file"
        }

        return "shared_file"
    }

    private fun querySize(uri: Uri): Long? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val local = uri.path?.let { File(it) }
            if (local != null && local.exists()) return local.length()
        }

        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) {
                val value = c.getLong(idx)
                if (value > 0L) return value
            }
        }

        return null
    }

    private fun queryMimeType(uri: Uri, fileName: String): String {
        val resolverType = context.contentResolver.getType(uri)
        if (!resolverType.isNullOrBlank()) return resolverType

        val guessed = URLConnection.guessContentTypeFromName(fileName)
        if (!guessed.isNullOrBlank()) return guessed

        return "application/octet-stream"
    }

    private fun requireConnection(): PairingInfo {
        return pairingInfo ?: error("Client not configured")
    }
}

