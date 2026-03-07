package com.example.localshare.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.localshare.LocalShareApp
import com.example.localshare.MainActivity
import com.example.localshare.data.model.CallFrame
import com.example.localshare.data.network.NetworkUtils
import com.example.localshare.data.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_ACCEPT_CALL && action != ACTION_REJECT_CALL) return

        val roomId = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty().ifBlank { "main" }
        val targetDevice = intent.getStringExtra(EXTRA_TARGET_DEVICE).orEmpty()
        val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()

        if (targetDevice.isBlank() || callId.isBlank()) {
            ChatNotificationHelper(context).cancelIncomingCallNotification()
            return
        }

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
                val signalType = if (action == ACTION_ACCEPT_CALL) "accept" else "reject"
                repo.sendCallFrame(
                    CallFrame(
                        type = signalType,
                        sender = sender,
                        targetDevice = targetDevice,
                        callId = callId,
                        timestamp = System.currentTimeMillis()
                    )
                )

                if (action == ACTION_ACCEPT_CALL) {
                    val openIntent = Intent(context, MainActivity::class.java).apply {
                        this.action = MainActivity.ACTION_OPEN_CHAT
                        putExtra(MainActivity.EXTRA_ROOM_ID, roomId)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    context.startActivity(openIntent)
                }
            } finally {
                ChatNotificationHelper(context).cancelIncomingCallNotification()
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_ACCEPT_CALL = "com.example.localshare.action.ACCEPT_CALL"
        const val ACTION_REJECT_CALL = "com.example.localshare.action.REJECT_CALL"

        const val EXTRA_ROOM_ID = "extra_room_id"
        const val EXTRA_TARGET_DEVICE = "extra_target_device"
        const val EXTRA_CALL_ID = "extra_call_id"
    }
}
