package com.example.localshare.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.localshare.LocalShareApp
import com.example.localshare.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class HostForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, 8080)
                val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
                val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty().ifBlank { "Host" }
                val maxPeers = intent.getIntExtra(EXTRA_MAX_PEERS, 8)

                startForeground(NOTIFICATION_ID, buildNotification())
                serviceScope.launch {
                    val app = application as LocalShareApp
                    app.container.repository.startHosting(
                        port = port,
                        token = token,
                        deviceName = deviceName,
                        maxPeers = maxPeers
                    )
                }
            }

            ACTION_STOP -> {
                serviceScope.launch {
                    val app = application as LocalShareApp
                    app.container.repository.stopHosting()
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.host_notification_title))
            .setContentText(getString(R.string.host_notification_text))
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "local_share_host"
        private const val NOTIFICATION_ID = 4001

        private const val ACTION_START = "com.example.localshare.action.START_HOST"
        private const val ACTION_STOP = "com.example.localshare.action.STOP_HOST"

        private const val EXTRA_PORT = "extra_port"
        private const val EXTRA_TOKEN = "extra_token"
        private const val EXTRA_DEVICE_NAME = "extra_device_name"
        private const val EXTRA_MAX_PEERS = "extra_max_peers"

        fun start(context: Context, port: Int, token: String, deviceName: String, maxPeers: Int) {
            val intent = Intent(context, HostForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
                putExtra(EXTRA_TOKEN, token)
                putExtra(EXTRA_DEVICE_NAME, deviceName)
                putExtra(EXTRA_MAX_PEERS, maxPeers)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HostForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
