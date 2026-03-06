package com.example.localshare.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.example.localshare.LocalShareApp
import com.example.localshare.data.network.NetworkUtils
import com.example.localshare.data.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REPLY) return

        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_REPLY_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (replyText.isBlank()) return

        val roomId = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty().ifBlank { "main" }
        val targetDevice = intent.getStringExtra(EXTRA_TARGET_DEVICE).orEmpty()

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? LocalShareApp ?: return@launch
                val repo = app.container.repository
                val store = SessionStore(context)
                val saved = store.getConnection()
                val sender = saved.sessionName.ifBlank { NetworkUtils.deviceName() }

                if (repo.connection.value == null) {
                    if (saved.baseUrl.isBlank() || saved.token.isBlank()) return@launch
                    val error = repo.connectToHost(
                        baseUrl = saved.baseUrl,
                        token = saved.token,
                        deviceName = sender
                    )
                    if (error != null) return@launch
                }

                repo.setRoom(roomId)
                repo.sendMessage(
                    body = replyText,
                    sender = sender,
                    targetDevice = targetDevice
                )
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "com.example.localshare.action.REPLY"
        const val KEY_REPLY_TEXT = "key_reply_text"
        const val EXTRA_ROOM_ID = "extra_room_id"
        const val EXTRA_TARGET_DEVICE = "extra_target_device"
    }
}

