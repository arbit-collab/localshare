package com.example.localshare.ui.screen

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localshare.data.network.QrCodeUtils
import com.example.localshare.data.session.AppDefaults
import com.example.localshare.ui.LocalShareViewModel

@Composable
fun HostScreen(
    vm: LocalShareViewModel,
    onBack: () -> Unit,
    onOpenChat: () -> Unit
) {
    val context = LocalContext.current
    val hostState by vm.hostState.collectAsStateWithLifecycleSafe()
    val peers by vm.peers.collectAsStateWithLifecycleSafe()
    val sessionName by vm.sessionName.collectAsStateWithLifecycleSafe()
    val connection by vm.connection.collectAsStateWithLifecycleSafe()

    var portText by rememberSaveable { mutableStateOf(AppDefaults.DEFAULT_PORT.toString()) }
    val token = AppDefaults.DEFAULT_PAIR_TOKEN
    var maxPeersText by rememberSaveable { mutableStateOf("8") }
    var showHotspotPrompt by remember { mutableStateOf(false) }

    var showEndDialog by remember { mutableStateOf(false) }
    var endingSession by remember { mutableStateOf(false) }
    var removingPeerId by remember { mutableStateOf("") }

    val hostPeerId = remember(peers, sessionName) {
        peers.filter { it.deviceName == sessionName }
            .minByOrNull { it.connectedAt }
            ?.id
            .orEmpty()
    }
    val visibleJoiners = peers.filter { it.id != hostPeerId }
    val hasActiveSession = hostState.isHosting || connection != null
    val canOpenChat = visibleJoiners.isNotEmpty()

    val payload = vm.buildPairingPayload()
    val qrBitmap = remember(payload) {
        if (payload.isBlank()) null else QrCodeUtils.generateQrBitmap(payload, size = 760)
    }

    if (showHotspotPrompt) {
        AlertDialog(
            onDismissRequest = { showHotspotPrompt = false },
            title = { Text("Turn On Mobile Hotspot") },
            text = {
                Text("Enable hotspot first. Joining phones must connect to this same hotspot network.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showHotspotPrompt = false
                    val port = portText.toIntOrNull() ?: AppDefaults.DEFAULT_PORT
                    val maxPeers = (maxPeersText.toIntOrNull() ?: 8).coerceIn(1, 100)
                    vm.startHosting(port = port, token = token.trim().ifBlank { AppDefaults.DEFAULT_PAIR_TOKEN }, maxPeers = maxPeers)
                }) {
                    Text("Start Hosting")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        showHotspotPrompt = false
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure {
                            Toast.makeText(context, "Could not open settings", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text("Open Settings")
                    }
                    TextButton(onClick = { showHotspotPrompt = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    if (showEndDialog) {
        AlertDialog(
            onDismissRequest = { if (!endingSession) showEndDialog = false },
            title = { Text("End session?") },
            text = {
                Text("Save a copy of messages and shared files before ending.")
            },
            confirmButton = {
                TextButton(enabled = !endingSession, onClick = {
                    endingSession = true
                    vm.endSession(saveCopy = true) { path ->
                        endingSession = false
                        showEndDialog = false
                        val msg = if (path.isNullOrBlank()) "Session ended" else "Saved at: $path"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        onBack()
                    }
                }) {
                    Text("Save & End")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !endingSession, onClick = {
                        endingSession = true
                        vm.endSession(saveCopy = false) {
                            endingSession = false
                            showEndDialog = false
                            Toast.makeText(context, "Session ended and cleared", Toast.LENGTH_SHORT).show()
                            onBack()
                        }
                    }) {
                        Text("End Without Save")
                    }
                    TextButton(enabled = !endingSession, onClick = { showEndDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Host Mode", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE6F4EA))) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("You are: $sessionName", fontWeight = FontWeight.SemiBold)
                Text("Start hosting to allow others to join this hotspot chat.")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Port") }
                )

                OutlinedTextField(
                    value = token,
                    onValueChange = {},
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Pair token (common)") },
                    readOnly = true
                )
                Text("Use this same token on every device for manual join.", style = MaterialTheme.typography.bodySmall)

                OutlinedTextField(
                    value = maxPeersText,
                    onValueChange = { maxPeersText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Max joining people") }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { showHotspotPrompt = true }, modifier = Modifier.weight(1f)) {
                        Text("Start Host")
                    }
                    Button(onClick = {
                        if (hasActiveSession) showEndDialog = true else vm.stopHosting()
                    }, modifier = Modifier.weight(1f)) {
                        Text("Stop")
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { if (hasActiveSession) showEndDialog = true else onBack() }, modifier = Modifier.weight(1f)) {
                Text("Back")
            }
            Button(
                onClick = {
                    if (!canOpenChat) {
                        Toast.makeText(context, "No people available to chat yet", Toast.LENGTH_SHORT).show()
                    } else {
                        onOpenChat()
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Open Chat")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Status", fontWeight = FontWeight.SemiBold)
                Text(if (hostState.isHosting) "Hosting active" else "Hosting stopped")
                if (hostState.isHosting) {
                    val hostIpLabel = if (hostState.ip == "0.0.0.0") "Detecting..." else hostState.ip
                    Text("Host IP: $hostIpLabel")
                    Text("Port: ${hostState.port}")
                    Text("Token: ${hostState.token}")
                    Text("Max joiners: ${hostState.maxPeers}")
                    if (hostState.ip == "0.0.0.0") {
                        Text("Hotspot IP is still initializing. Wait a few seconds.")
                    }
                }
            }
        }

        if (hostState.isHosting) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pairing", fontWeight = FontWeight.SemiBold)
                    Text(payload)

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        qrBitmap?.let { bitmap ->
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "pairing qr",
                                modifier = Modifier
                                    .size(240.dp)
                                    .background(Color.White, RoundedCornerShape(12.dp))
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Connected joiners (${visibleJoiners.size})", fontWeight = FontWeight.SemiBold)
                if (visibleJoiners.isEmpty()) {
                    Text("No joiners connected yet")
                } else {
                    visibleJoiners.forEach { peer ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("- ${peer.deviceName}")
                            TextButton(
                                enabled = removingPeerId != peer.id,
                                onClick = {
                                    removingPeerId = peer.id
                                    vm.removePeer(peer.id) { ok ->
                                        removingPeerId = ""
                                        Toast.makeText(
                                            context,
                                            if (ok) "Removed ${peer.deviceName}" else "Failed to remove ${peer.deviceName}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            ) {
                                Text(if (removingPeerId == peer.id) "Removing..." else "Remove")
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}


