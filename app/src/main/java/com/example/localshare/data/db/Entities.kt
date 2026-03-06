package com.example.localshare.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.localshare.data.model.TransferDirection
import com.example.localshare.data.model.TransferStatus

@Entity(
    tableName = "messages",
    indices = [Index(value = ["dedupeKey"], unique = true)]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dedupeKey: String,
    val roomId: String,
    val sender: String,
    val receiver: String,
    val body: String,
    val replyToMessageKey: String = "",
    val replyToSender: String = "",
    val replyToBody: String = "",
    val timestamp: Long,
    val outgoing: Boolean
)

@Entity(
    tableName = "reactions",
    indices = [
        Index(value = ["roomId", "messageKey"]),
        Index(value = ["messageKey", "sender"], unique = true)
    ]
)
data class ReactionEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val messageKey: String,
    val sender: String,
    val emoji: String,
    val timestamp: Long
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val sender: String,
    val json: String,
    val timestamp: Long
)

@Entity(tableName = "files")
data class FileEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val storedPath: String,
    val owner: String,
    val targetDevice: String,
    val createdAt: Long
)

@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val id: String,
    val fileId: String?,
    val fileName: String,
    val direction: TransferDirection,
    val status: TransferStatus,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSecond: Long,
    val etaSeconds: Long,
    val updatedAt: Long,
    val error: String?
)
