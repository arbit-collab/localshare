package com.example.localshare.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localshare.ui.LocalShareViewModel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun JoinScreen(
    vm: LocalShareViewModel,
    onBack: () -> Unit,
    onConnected: () -> Unit
) {
    val context = LocalContext.current
    val suggestions by vm.suggestedIps.collectAsStateWithLifecycleSafe()
    val sessionName by vm.sessionName.collectAsStateWithLifecycleSafe()

    var ip by rememberSaveable { mutableStateOf("192.168.43.1") }
    var port by rememberSaveable { mutableStateOf("8080") }
    var token by rememberSaveable { mutableStateOf("") }
    var pairingText by rememberSaveable { mutableStateOf("") }
    var connecting by rememberSaveable { mutableStateOf(false) }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val content = result.contents ?: return@rememberLauncherForActivityResult
        val parsed = vm.parsePairingPayload(content)
        if (parsed != null) {
            ip = parsed.baseUrl.removePrefix("http://").substringBefore(':')
            port = parsed.port.toString()
            token = parsed.token
        } else {
            pairingText = content
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Join Host", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your name: $sessionName", fontWeight = FontWeight.SemiBold)
                Text("Connect only after this phone joins the same hotspot as host.")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onBack, modifier = Modifier.weight(1f)) { Text("Back") }
            Button(
                onClick = {
                    val options = ScanOptions().apply {
                        setPrompt("Scan host QR")
                        setBeepEnabled(false)
                        setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        setOrientationLocked(false)
                    }
                    scanLauncher.launch(options)
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Scan QR")
            }
        }

        OutlinedTextField(
            value = ip,
            onValueChange = { ip = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Host IP") }
        )

        OutlinedTextField(
            value = port,
            onValueChange = { port = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Port") }
        )

        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Pair token") }
        )

        Button(
            onClick = {
                val hostIp = ip.trim()
                if (!vm.isSameNetworkAsHost(hostIp)) {
                    Toast.makeText(
                        context,
                        "Join failed: connect this phone to the same hotspot LAN as host",
                        Toast.LENGTH_LONG
                    ).show()
                    return@Button
                }

                val cleanPort = port.toIntOrNull() ?: 8080
                val baseUrl = "http://$hostIp:$cleanPort"
                connecting = true
                vm.connectToHost(baseUrl = baseUrl, token = token.trim()) { ok, error ->
                    connecting = false
                    if (ok) {
                        onConnected()
                    } else {
                        Toast.makeText(
                            context,
                            if (error.isBlank()) "Could not connect" else error,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !connecting
        ) {
            if (connecting) {
                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
            }
            Text(if (connecting) "Connecting..." else "Connect")
        }

        if (pairingText.isNotBlank()) {
            OutlinedTextField(
                value = pairingText,
                onValueChange = { pairingText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Paste pairing text") }
            )
            Button(
                onClick = {
                    vm.parsePairingPayload(pairingText)?.let { p ->
                        ip = p.baseUrl.removePrefix("http://").substringBefore(':')
                        port = p.port.toString()
                        token = p.token
                    }
                }
            ) {
                Text("Parse")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Suggested host IPs", fontWeight = FontWeight.SemiBold)
                suggestions.forEach { candidate ->
                    Text(text = candidate, modifier = Modifier.clickable { ip = candidate })
                }
            }
        }
    }
}

