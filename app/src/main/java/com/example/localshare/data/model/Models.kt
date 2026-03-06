package com.example.localshare.data.model

import kotlinx.serialization.Serializable

@Serializable
data class PairingInfo(
    val baseUrl: String,
    val token: String,
    val hostName: String = "",
    val port: Int = 8080
)

@Serializable
data class ChatEnvelope(
    val id: String,
    val type: String,
    val roomId: String,
    val sender: String,
    val targetDevice: String = "",
    val message: String = "",
    val noteJson: String = "",
    val fileId: String = "",
    val fileName: String = "",
    val fileMimeType: String = "",
    val fileSizeBytes: Long = 0L,
    val reactionToId: String = "",
    val reactionEmoji: String = "",
    val replyToMessageId: String = "",
    val replyToSender: String = "",
    val replyToBody: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class CallFrame(
    val type: String = "audio",
    val sender: String,
    val targetDevice: String = "",
    val callId: String = "",
    val audioBase64: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class JoinCheckDto(
    val allowed: Boolean,
    val reason: String = "",
    val currentPeers: Int = 0,
    val maxPeers: Int = 0
)

@Serializable
data class NotePayload(
    val id: String,
    val roomId: String,
    val sender: String,
    val json: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class FileMetaDto(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val uploadedBy: String,
    val targetDevice: String = "",
    val uploadedAt: Long
)

@Serializable
data class PeerDto(
    val id: String,
    val deviceName: String,
    val connectedAt: Long
)

enum class TransferDirection {
    INCOMING,
    OUTGOING
}

enum class TransferStatus {
    QUEUED,
    IN_PROGRESS,
    COMPLETED,
    FAILED
}
