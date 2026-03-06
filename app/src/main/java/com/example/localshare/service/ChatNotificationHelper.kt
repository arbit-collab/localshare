package com.example.localshare.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.example.localshare.MainActivity
import com.example.localshare.R

class ChatNotificationHelper(
    private val context: Context
) {
    private val appContext = context.applicationContext
    private val historyLock = Any()
    private val history = ArrayDeque<HistoryEntry>()

    init {
        createChannel()
    }

    fun notifyIncomingMessage(
        sender: String,
        message: String,
        roomId: String,
        targetDevice: String
    ) {
        val title = sender.ifBlank { appContext.getString(R.string.app_name) }
        val preview = message.ifBlank { appContext.getString(R.string.chat_notification_new_message) }
        notifyMerged(
            roomId = roomId,
            sender = title,
            preview = preview,
            replyTarget = targetDevice.ifBlank { sender }
        )
    }

    fun notifyIncomingFile(sender: String, fileName: String, roomId: String) {
        val title = sender.ifBlank { appContext.getString(R.string.app_name) }
        val preview = appContext.getString(R.string.chat_notification_file_template, fileName)
        notifyMerged(
            roomId = roomId,
            sender = title,
            preview = preview,
            replyTarget = sender
        )
    }

    private fun notifyMerged(
        roomId: String,
        sender: String,
        preview: String,
        replyTarget: String
    ) {
        if (!canNotify()) return

        val snapshot = synchronized(historyLock) {
            history.addLast(HistoryEntry(sender = sender, text = preview, ts = System.currentTimeMillis()))
            while (history.size > MAX_HISTORY) history.removeFirst()
            history.toList()
        }
        val userPerson = Person.Builder().setName("You").build()

        val style = NotificationCompat.MessagingStyle(userPerson)
            .setConversationTitle(appContext.getString(R.string.app_name))

        snapshot.forEach { entry ->
            style.addMessage(entry.text, entry.ts, Person.Builder().setName(entry.sender).build())
        }

        val notification = NotificationCompat.Builder(appContext, CHAT_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(sender)
            .setContentText(preview)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setStyle(style)
            .setContentIntent(buildOpenAppIntent(roomId))
            .addAction(buildReplyAction(roomId = roomId, targetDevice = replyTarget))
            .build()

        NotificationManagerCompat.from(appContext).notify(MERGED_NOTIFICATION_ID, notification)
    }

    private fun buildReplyAction(roomId: String, targetDevice: String): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(NotificationReplyReceiver.KEY_REPLY_TEXT)
            .setLabel(appContext.getString(R.string.notification_reply_hint))
            .build()

        val replyIntent = Intent(appContext, NotificationReplyReceiver::class.java).apply {
            action = NotificationReplyReceiver.ACTION_REPLY
            putExtra(NotificationReplyReceiver.EXTRA_ROOM_ID, roomId)
            putExtra(NotificationReplyReceiver.EXTRA_TARGET_DEVICE, targetDevice)
        }

        val replyPendingIntent = PendingIntent.getBroadcast(
            appContext,
            ("reply|$roomId|$targetDevice").hashCode(),
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        return NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            appContext.getString(R.string.notification_reply),
            replyPendingIntent
        ).addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()
    }

    private fun canNotify(): Boolean {
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHAT_CHANNEL_ID,
            appContext.getString(R.string.chat_notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.chat_notification_channel_desc)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildOpenAppIntent(roomId: String): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_CHAT
            putExtra(MainActivity.EXTRA_ROOM_ID, roomId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            ("open|$roomId").hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private data class HistoryEntry(
        val sender: String,
        val text: String,
        val ts: Long
    )

    companion object {
        private const val CHAT_CHANNEL_ID = "local_share_chat"
        private const val MERGED_NOTIFICATION_ID = 7001
        private const val MAX_HISTORY = 12
    }
}

