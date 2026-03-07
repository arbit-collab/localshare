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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localshare.data.session.AppDefaults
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

    var ip by rememberSaveable { mutableStateOf(AppDefaults.DEFAULT_HOST_IP) }
    var ipEdited by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf(AppDefaults.DEFAULT_PORT.toString()) }
    val pairToken = AppDefaults.DEFAULT_PAIR_TOKEN
    var pairingText by rememberSaveable { mutableStateOf("") }
    var connecting by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(suggestions, ipEdited) {
        if (!ipEdited && suggestions.isNotEmpty()) {
            ip = suggestions.first()
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val content = result.contents ?: return@rememberLauncherForActivityResult
        val parsed = vm.parsePairingPayload(content)
        if (parsed != null) {
            ip = parsed.baseUrl.removePrefix("http://").substringBefore(':')
            port = parsed.port.toString()
            ipEdited = true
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
                Text("Join the same hotspot as host, enter host IP, then connect.")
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
            onValueChange = { ip = it; ipEdited = true },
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
            value = pairToken,
            onValueChange = {},
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Pair token (common)") },
            readOnly = true
        )

        Button(
            onClick = {
                val hostIp = ip.trim()
                if (!vm.isWifiConnected()) {
                    Toast.makeText(context, "Connect to the host hotspot Wi-Fi first", Toast.LENGTH_SHORT).show()
                    return@Button
                }

                if (hostIp.isBlank()) {
                    Toast.makeText(context, "Enter host IP", Toast.LENGTH_SHORT).show()
                    return@Button
                }

                if (!vm.isSameNetworkAsHost(hostIp)) {
                    Toast.makeText(
                        context,
                        "Could not verify same subnet. Trying common hotspot IPs anyway.",
                        Toast.LENGTH_SHORT
                    ).show()
                }

                val cleanPort = port.toIntOrNull() ?: AppDefaults.DEFAULT_PORT
                connecting = true

                val subnet = hostIp.substringBeforeLast('.', "")
                val candidateIps = linkedSetOf<String>().apply {
                    add(hostIp)
                    suggestions.forEach { add(it) }

                    if (subnet.isNotBlank()) {
                        add("$subnet.1")
                        add("$subnet.43")
                        add("$subnet.100")
                        add("$subnet.137")
                        add("$subnet.254")
                    }

                    add("192.168.43.1")
                    add("192.168.137.1")
                    add("192.168.1.1")
                    add("10.0.0.1")
                    add("172.20.10.1")
                }.filter { it.isNotBlank() }

                fun attemptConnect(index: Int, lastError: String) {
                    if (index >= candidateIps.size || index >= 8) {
                        connecting = false
                        Toast.makeText(
                            context,
                            if (lastError.isBlank()) "Could not connect. Ensure both phones are on the same hotspot, mobile data fallback is off, and AP isolation is OFF." else lastError,
                            Toast.LENGTH_LONG
                        ).show()
                        return
                    }

                    val tryBaseUrl = "http://${candidateIps[index]}:$cleanPort"
                    vm.connectToHost(baseUrl = tryBaseUrl, token = pairToken) { ok, error ->
                        if (ok) {
                            connecting = false
                            onConnected()
                        } else {
                            val canRetry = index + 1 < candidateIps.size
                            if (canRetry) {
                                attemptConnect(index + 1, error)
                            } else {
                                connecting = false
                                Toast.makeText(
                                    context,
                                    if (error.isBlank()) "Could not connect. Ensure both phones are on the same hotspot, mobile data fallback is off, and AP isolation is OFF." else error,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                }

                attemptConnect(index = 0, lastError = "")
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
                        ipEdited = true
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
                    Text(
                        text = candidate,
                        modifier = Modifier.clickable {
                            ip = candidate
                            ipEdited = true
                        }
                    )
                }
            }
        }
    }
}
