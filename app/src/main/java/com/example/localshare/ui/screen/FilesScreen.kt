package com.example.localshare.ui.screen

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.localshare.ui.LocalShareViewModel

@Composable
fun FilesScreen(
    vm: LocalShareViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val files by vm.files.collectAsStateWithLifecycleSafe()
    val transfers by vm.transfers.collectAsStateWithLifecycleSafe()

    var pendingSaveFileId by remember { mutableStateOf<String?>(null) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.uploadFile(uri, "")
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val fileId = pendingSaveFileId
        if (uri != null && fileId != null) {
            vm.saveFileToSaf(fileId, uri) { ok ->
                Toast.makeText(context, if (ok) "Saved to destination" else "Save failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onBack) { Text("Back") }
            Button(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text("Pick File") }
        }

        Text("Files")
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(files, key = { it.id }) { file ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(file.fileName)
                        Text("Owner: ${file.owner}")
                        Text("Size: ${file.sizeBytes} bytes")

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.downloadFile(file.id) }) {
                                Text("Download")
                            }
                            Button(onClick = {
                                pendingSaveFileId = file.id
                                saveFileLauncher.launch(file.fileName)
                            }) {
                                Text("Save to Downloads")
                            }
                        }
                    }
                }
            }
        }

        Text("Transfers")
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(transfers, key = { it.id }) { t ->
                val progress = if (t.totalBytes > 0) (t.transferredBytes.toFloat() / t.totalBytes.toFloat()) else 0f
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${t.fileName} • ${t.direction}")
                        Text("${t.status} • ${t.speedBytesPerSecond} B/s • ETA ${t.etaSeconds}s")
                        LinearProgressIndicator(
                            progress = progress.coerceIn(0f, 1f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

