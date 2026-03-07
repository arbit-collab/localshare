package com.example.localshare.ui.screen

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localshare.ui.LocalShareViewModel
import java.io.File
import java.util.Locale

@Composable
fun FilesScreen(
    vm: LocalShareViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val files by vm.files.collectAsStateWithLifecycleSafe()
    val transfers by vm.transfers.collectAsStateWithLifecycleSafe()

    var pendingSaveFileId by remember { mutableStateOf<String?>(null) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            vm.uploadFiles(uris, "")
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val fileId = pendingSaveFileId
        if (uri != null && fileId != null) {
            vm.saveFileToSaf(fileId, uri) { ok ->
                Toast.makeText(context, if (ok) "Saved" else "Save failed", Toast.LENGTH_SHORT).show()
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
                val hasLocal = remember(file.storedPath) { hasLocalCopy(file.storedPath) }
                val imagePreview = remember(file.storedPath, file.fileName, file.mimeType) {
                    if (!hasLocal || !isImageFile(file.fileName, file.mimeType)) return@remember null
                    BitmapFactory.decodeFile(file.storedPath)?.asImageBitmap()
                }
                val textPreview = remember(file.storedPath, file.fileName, file.mimeType) {
                    if (!hasLocal || !isTextPreviewable(file.fileName, file.mimeType)) return@remember null
                    readTextPreview(file.storedPath)
                }
                val canPreview = isImageFile(file.fileName, file.mimeType) || isTextPreviewable(file.fileName, file.mimeType)

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(file.fileName, fontWeight = FontWeight.SemiBold)
                        Text("Owner: ${file.owner}")
                        Text("Size: ${file.sizeBytes} bytes", style = MaterialTheme.typography.bodySmall)

                        if (imagePreview != null) {
                            Image(
                                bitmap = imagePreview,
                                contentDescription = file.fileName,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                                contentScale = ContentScale.Crop
                            )
                        }

                        if (!textPreview.isNullOrBlank()) {
                            Text(
                                text = textPreview,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 6
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                pendingSaveFileId = file.id
                                saveFileLauncher.launch(file.fileName)
                            }) {
                                Text("Save")
                            }

                            if (canPreview && !hasLocal) {
                                Button(onClick = {
                                    if (isImageFile(file.fileName, file.mimeType)) {
                                        vm.ensureInlineMedia(file.id) { localPath ->
                                            val message = if (localPath.isNullOrBlank()) {
                                                "Preview failed"
                                            } else {
                                                "Preview ready"
                                            }
                                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        vm.downloadFile(file.id) { ok ->
                                            Toast.makeText(
                                                context,
                                                if (ok) "Preview ready" else "Preview download failed",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }) {
                                    Text("Preview")
                                }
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
                        Text("${t.fileName} | ${t.direction}")
                        Text("${t.status} | ${t.speedBytesPerSecond} B/s | ETA ${t.etaSeconds}s")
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

private fun hasLocalCopy(path: String): Boolean {
    if (path.isBlank()) return false
    val file = File(path)
    return file.exists() && file.length() > 0L
}

private fun isImageFile(fileName: String, mimeType: String): Boolean {
    if (mimeType.startsWith("image/", ignoreCase = true)) return true
    val lower = fileName.lowercase(Locale.US)
    return lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") ||
        lower.endsWith(".png") ||
        lower.endsWith(".webp") ||
        lower.endsWith(".gif")
}

private fun isTextPreviewable(fileName: String, mimeType: String): Boolean {
    if (mimeType.startsWith("text/", ignoreCase = true)) return true
    val lower = fileName.lowercase(Locale.US)
    return lower.endsWith(".json") || lower.endsWith(".txt") || lower.endsWith(".log")
}

private fun readTextPreview(path: String): String? {
    val file = File(path)
    if (!file.exists()) return null

    return runCatching {
        file.inputStream().bufferedReader().use { reader ->
            val chunk = CharArray(700)
            val count = reader.read(chunk)
            if (count <= 0) return@use null
            String(chunk, 0, count).trim()
        }
    }.getOrNull()
}
