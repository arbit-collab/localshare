package com.example.localshare

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.localshare.ui.LocalShareNav
import com.example.localshare.ui.LocalShareViewModel
import com.example.localshare.ui.theme.LocalShareTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val startupPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val pendingOpenRoom = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissionsOnFirstLaunch()
        consumeOpenChatIntent(intent)

        setContent {
            val vm: LocalShareViewModel = viewModel()
            val themeMode by vm.themeMode.collectAsState()

            LocalShareTheme(themeMode = themeMode) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LocalShareNav(
                        vm = vm,
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                                )
                            ),
                        notificationOpenRoom = pendingOpenRoom,
                        onNotificationRoomHandled = { pendingOpenRoom.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenChatIntent(intent)
    }

    private fun consumeOpenChatIntent(intent: Intent?) {
        if (intent?.action != ACTION_OPEN_CHAT) return
        val room = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty().ifBlank { "main" }
        pendingOpenRoom.value = room
    }

    private fun requestPermissionsOnFirstLaunch() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PERMISSIONS_REQUESTED, false)) return

        val wanted = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }

        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            startupPermissionsLauncher.launch(missing.toTypedArray())
        }

        prefs.edit().putBoolean(KEY_PERMISSIONS_REQUESTED, true).apply()
    }

    companion object {
        const val ACTION_OPEN_CHAT = "com.example.localshare.action.OPEN_CHAT"
        const val EXTRA_ROOM_ID = "extra_room_id"

        private const val PREFS_NAME = "localshare_runtime_permissions"
        private const val KEY_PERMISSIONS_REQUESTED = "permissions_requested"
    }
}
