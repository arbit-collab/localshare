package com.example.localshare.ui.screen

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.localshare.data.db.TransferEntity
import com.example.localshare.data.model.TransferDirection
import com.example.localshare.data.model.TransferStatus
import com.example.localshare.service.LiveCallEngine
import com.example.localshare.service.WalkieTalkieRecorder
import com.example.localshare.ui.LocalShareViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: LocalShareViewModel,
    roomId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    val messages by vm.messages.collectAsStateWithLifecycleSafe()
    val reactions by vm.reactions.collectAsStateWithLifecycleSafe()
    val files by vm.files.collectAsStateWithLifecycleSafe()
    val transfers by vm.transfers.collectAsStateWithLifecycleSafe()
    val peers by vm.peers.collectAsStateWithLifecycleSafe()
    val sessionName by vm.sessionName.collectAsStateWithLifecycleSafe()

    var input by rememberSaveable { mutableStateOf("") }
    var selectedTarget by rememberSaveable { mutableStateOf("") }
    var pendingSaveFileId by remember { mutableStateOf<String?>(null) }
    var showAttachMenu by remember { mutableStateOf(false) }

    var showEndDialog by remember { mutableStateOf(false) }
    var removedByHostPrompt by remember { mutableStateOf(false) }
    var sessionEndedPrompt by remember { mutableStateOf(false) }
    var endingSession by remember { mutableStateOf(false) }
    var reactionTarget by remember { mutableStateOf<ChatItem.TextMessage?>(null) }
    var messageActionTarget by remember { mutableStateOf<ChatItem.TextMessage?>(null) }
    var replyingTo by remember { mutableStateOf<ChatItem.TextMessage?>(null) }

    var inCall by remember { mutableStateOf(false) }
    var outgoingRinging by remember { mutableStateOf(false) }
    var activeCallPeer by remember { mutableStateOf("") }
    var activeCallId by remember { mutableStateOf("") }
    var incomingCallFrom by remember { mutableStateOf("") }

    var isRecordingMessage by remember { mutableStateOf(false) }
    var recordingStartedAt by remember { mutableLongStateOf(0L) }
    var voiceDraftFile by remember { mutableStateOf<File?>(null) }
    var voiceDraftDurationMs by remember { mutableLongStateOf(0L) }

    var hasRecordPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    val listState = rememberLazyListState()
    val recorder = remember { WalkieTalkieRecorder() }
    val liveCallEngine = remember { LiveCallEngine() }
    val mediaPlayerState = remember { mutableStateOf<MediaPlayer?>(null) }
    val requestedInlineIds = remember { mutableStateListOf<String>() }
    val ringtone: Ringtone? = remember {
        runCatching {
            RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
        }.getOrNull()
    }

    val requestRecordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasRecordPermission = granted
        if (!granted) Toast.makeText(context, "Microphone permission is required", Toast.LENGTH_SHORT).show()
    }

    val pickFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.uploadFiles(uris, selectedTarget)
    }

    val pickPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.uploadFiles(uris, selectedTarget)
    }

    val takeCameraPhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val imageFile = saveCapturedBitmap(context, bitmap)
            if (imageFile != null) vm.uploadFile(Uri.fromFile(imageFile), selectedTarget)
            else Toast.makeText(context, "Unable to save captured photo", Toast.LENGTH_SHORT).show()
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

    val hostPeerId = remember(peers, sessionName) {
        peers.filter { it.deviceName == sessionName }
            .minByOrNull { it.connectedAt }
            ?.id
            .orEmpty()
    }

    val peerNames = remember(peers, hostPeerId) {
        peers.filter { it.id != hostPeerId }
            .map { it.deviceName }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    val hasRemotePeers = remember(peers, hostPeerId) {
        peers.any { it.id != hostPeerId }
    }

    val activeUploads = remember(transfers) {
        transfers
            .filter { it.direction == TransferDirection.OUTGOING }
            .filter { it.status == TransferStatus.QUEUED || it.status == TransferStatus.IN_PROGRESS }
            .sortedByDescending { it.updatedAt }
            .take(6)
    }

    BackHandler { onBack() }

    LaunchedEffect(roomId) { vm.setRoom(roomId) }

    LaunchedEffect(peerNames, selectedTarget) {
        if (selectedTarget.isNotBlank() && selectedTarget !in peerNames) selectedTarget = ""
    }

    LaunchedEffect(inCall, hasRecordPermission, activeCallPeer, activeCallId) {
        if (inCall) {
            if (!hasRecordPermission) {
                requestRecordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                inCall = false
                if (activeCallPeer.isNotBlank() && activeCallId.isNotBlank()) {
                    vm.sendCallSignal("reject", activeCallPeer, activeCallId)
                }
            } else {
                liveCallEngine.startCapture(context) { chunk ->
                    vm.sendCallAudioChunk(chunk, activeCallPeer, activeCallId)
                }
            }
        } else {
            liveCallEngine.stopCall()
        }
    }

    LaunchedEffect(Unit) {
        vm.incomingCallFrames.collect { frame ->
            when (frame.type) {
                "ring" -> {
                    if (!inCall && !outgoingRinging) {
                        incomingCallFrom = frame.sender
                        activeCallPeer = frame.sender
                        activeCallId = frame.callId
                        runCatching { ringtone?.play() }
                    }
                }
                "accept" -> {
                    if (outgoingRinging && frame.sender == activeCallPeer && frame.callId == activeCallId) {
                        outgoingRinging = false
                        inCall = true
                        runCatching { ringtone?.stop() }
                    }
                }
                "reject", "end" -> {
                    if (frame.sender == activeCallPeer && frame.callId == activeCallId) {
                        outgoingRinging = false
                        inCall = false
                        incomingCallFrom = ""
                        activeCallPeer = ""
                        activeCallId = ""
                        runCatching { ringtone?.stop() }
                    }
                }
                "audio" -> {
                    if (!inCall || frame.sender != activeCallPeer || frame.callId != activeCallId) return@collect
                    if (frame.audioBase64.isBlank()) return@collect
                    val chunk = runCatching { Base64.decode(frame.audioBase64, Base64.DEFAULT) }.getOrNull() ?: return@collect
                    runCatching { liveCallEngine.playChunk(chunk) }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        vm.removedByHostEvents.collect {
            removedByHostPrompt = true
            runCatching { ringtone?.stop() }
            inCall = false
            outgoingRinging = false
            incomingCallFrom = ""
            activeCallPeer = ""
            activeCallId = ""
            liveCallEngine.stopCall()
        }
    }

    LaunchedEffect(Unit) {
        vm.sessionEndedEvents.collect {
            sessionEndedPrompt = true
            runCatching { ringtone?.stop() }
            inCall = false
            outgoingRinging = false
            incomingCallFrom = ""
            activeCallPeer = ""
            activeCallId = ""
            liveCallEngine.stopCall()
        }
    }

    val chatItems = remember(messages, files, sessionName) {
        buildList<ChatItem> {
            messages.forEach { m ->
                add(
                    ChatItem.TextMessage(
                        key = "msg_${m.id}",
                        timestamp = m.timestamp,
                        messageKey = m.dedupeKey,
                        sender = m.sender,
                        receiver = m.receiver,
                        outgoing = m.outgoing,
                        text = m.body,
                        replyToMessageKey = m.replyToMessageKey,
                        replyToSender = m.replyToSender,
                        replyToBody = m.replyToBody
                    )
                )
            }
            files.forEach { f ->
                add(
                    ChatItem.FileMessage(
                        key = "file_${f.id}",
                        timestamp = f.createdAt,
                        sender = f.owner,
                        receiver = f.targetDevice,
                        fileId = f.id,
                        fileName = f.fileName,
                        mimeType = f.mimeType,
                        storedPath = f.storedPath,
                        sizeBytes = f.sizeBytes,
                        outgoing = f.owner.equals(sessionName, ignoreCase = true)
                    )
                )
            }
        }.sortedBy { it.timestamp }
    }

    val reactionSummaryByMessage = remember(reactions) {
        reactions.groupBy { it.messageKey }.mapValues { (_, group) ->
            group.groupBy { it.emoji }
                .map { (emoji, list) -> "$emoji ${list.size}" }
                .joinToString("  ")
        }
    }

    LaunchedEffect(chatItems.size) {
        if (chatItems.isNotEmpty()) listState.animateScrollToItem(chatItems.lastIndex)
    }

    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            runCatching { ringtone?.stop() }
            liveCallEngine.release()
            mediaPlayerState.value?.release()
            mediaPlayerState.value = null
        }
    }

    if (showEndDialog) {
        AlertDialog(
            onDismissRequest = { if (!endingSession) showEndDialog = false },
            title = { Text("End session?") },
            text = { Text("Save a copy before ending this session?") },
            confirmButton = {
                TextButton(enabled = !endingSession, onClick = {
                    endingSession = true
                    vm.endSession(saveCopy = true) { path ->
                        endingSession = false
                        showEndDialog = false
                        Toast.makeText(context, if (path.isNullOrBlank()) "Session ended" else "Saved at: $path", Toast.LENGTH_LONG).show()
                        onBack()
                    }
                }) { Text("Save & End") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !endingSession, onClick = {
                        endingSession = true
                        vm.endSession(saveCopy = false) {
                            endingSession = false
                            showEndDialog = false
                            Toast.makeText(context, "Session ended", Toast.LENGTH_SHORT).show()
                            onBack()
                        }
                    }) { Text("End Without Save") }
                    TextButton(enabled = !endingSession, onClick = { showEndDialog = false }) { Text("Cancel") }
                }
            }
        )
    }

    if (removedByHostPrompt) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Disconnected") },
            text = { Text("You were removed by host") },
            confirmButton = {
                TextButton(onClick = {
                    removedByHostPrompt = false
                    onBack()
                }) { Text("OK") }
            }
        )
    }

    if (sessionEndedPrompt) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Session ended") },
            text = { Text("Host ended the session") },
            confirmButton = {
                TextButton(onClick = {
                    sessionEndedPrompt = false
                    onBack()
                }) { Text("OK") }
            }
        )
    }

    if (incomingCallFrom.isNotBlank() && !inCall) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Incoming call") },
            text = { Text("$incomingCallFrom is calling") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { ringtone?.stop() }
                    vm.sendCallSignal("accept", incomingCallFrom, activeCallId)
                    inCall = true
                    outgoingRinging = false
                    activeCallPeer = incomingCallFrom
                    incomingCallFrom = ""
                }) { Text("Accept") }
            },
            dismissButton = {
                TextButton(onClick = {
                    runCatching { ringtone?.stop() }
                    vm.sendCallSignal("reject", incomingCallFrom, activeCallId)
                    incomingCallFrom = ""
                    activeCallPeer = ""
                    activeCallId = ""
                    inCall = false
                    outgoingRinging = false
                }) { Text("Reject") }
            }
        )
    }

    messageActionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { messageActionTarget = null },
            title = { Text("Message actions") },
            text = {
                Text(target.text, maxLines = 3)
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("message", target.text))
                        Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
                        messageActionTarget = null
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        replyingTo = target
                        if (target.receiver.isNotBlank()) {
                            selectedTarget = if (target.outgoing) target.receiver else target.sender
                        }
                        messageActionTarget = null
                    }) { Text("Reply") }
                    TextButton(onClick = {
                        messageActionTarget = null
                        reactionTarget = target
                    }) { Text("React") }
                }
            },
            dismissButton = {
                TextButton(onClick = { messageActionTarget = null }) { Text("Close") }
            }
        )
    }

    reactionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { reactionTarget = null },
            title = { Text("React") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("\uD83D\uDC4D", "\u2764\uFE0F", "\uD83D\uDE02", "\uD83D\uDE2E", "\uD83D\uDE22", "\uD83D\uDE4F").forEach { emoji ->
                        TextButton(onClick = {
                            if (!hasRemotePeers) {
                                Toast.makeText(context, "No people available to sync reaction", Toast.LENGTH_SHORT).show()
                            } else {
                                val targetDevice = if (target.receiver.isBlank()) "" else if (target.outgoing) target.receiver else target.sender
                                vm.sendReaction(target.messageKey, emoji, targetDevice)
                            }
                            reactionTarget = null
                        }) { Text(emoji) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { reactionTarget = null }) { Text("Close") } }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            title = {
                Column {
                    Text("LocalShare Chat", fontWeight = FontWeight.SemiBold)
                    val status = when {
                        inCall -> "Call in progress"
                        outgoingRinging -> "Calling $activeCallPeer..."
                        else -> "${peerNames.size} people available"
                    }
                    Text(status, style = MaterialTheme.typography.labelSmall)
                }
            },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            actions = {
                TextButton(onClick = { showEndDialog = true }) { Text("End") }
                TextButton(onClick = {
                    when {
                        inCall -> {
                            vm.sendCallSignal("end", activeCallPeer, activeCallId)
                            inCall = false
                            activeCallPeer = ""
                            activeCallId = ""
                        }
                        outgoingRinging -> {
                            vm.sendCallSignal("end", activeCallPeer, activeCallId)
                            outgoingRinging = false
                            activeCallPeer = ""
                            activeCallId = ""
                            runCatching { ringtone?.stop() }
                        }
                        else -> {
                            if (!hasRemotePeers) {
                                Toast.makeText(context, "No people available to call", Toast.LENGTH_SHORT).show()
                            } else if (selectedTarget.isBlank()) {
                                Toast.makeText(context, "Select a person before calling", Toast.LENGTH_SHORT).show()
                            } else {
                                val callId = UUID.randomUUID().toString()
                                activeCallId = callId
                                activeCallPeer = selectedTarget
                                outgoingRinging = true
                                vm.sendCallSignal("ring", selectedTarget, callId)
                            }
                        }
                    }
                }) {
                    Text(if (inCall) "End Call" else if (outgoingRinging) "Cancel" else "Call")
                }
            }
        )

        RecipientChooser(
            peers = peerNames,
            selectedTarget = selectedTarget,
            onSelect = { selectedTarget = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
        )

        if (activeUploads.isNotEmpty()) {
            UploadProgressPanel(
                uploads = activeUploads,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(chatItems, key = { it.key }) { item ->
                when (item) {
                    is ChatItem.TextMessage -> ChatBubble(
                        sender = item.sender,
                        receiver = item.receiver,
                        body = item.text,
                        outgoing = item.outgoing,
                        replyToSender = item.replyToSender,
                        replyToBody = item.replyToBody,
                        reactionSummary = reactionSummaryByMessage[item.messageKey].orEmpty(),
                        onLongPress = { messageActionTarget = item },
                        onSwipeReply = {
                            replyingTo = item
                            if (item.receiver.isNotBlank()) {
                                selectedTarget = if (item.outgoing) item.receiver else item.sender
                            }
                        }
                    )

                    is ChatItem.FileMessage -> {
                        if (item.shouldAutoInlineFetch() && item.fileId !in requestedInlineIds) {
                            LaunchedEffect(item.fileId) {
                                requestedInlineIds += item.fileId
                                vm.prefetchInlineMedia(item.fileId)
                            }
                        }

                        FileBubble(
                            item = item,
                            onSave = {
                                pendingSaveFileId = item.fileId
                                saveFileLauncher.launch(item.fileName)
                            },
                            onLoadInline = {
                                vm.ensureInlineMedia(item.fileId) { localPath ->
                                    if (localPath.isNullOrBlank()) {
                                        Toast.makeText(context, "Preview failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onPlay = {
                                vm.ensureInlineMedia(item.fileId) { localPath ->
                                    if (localPath.isNullOrBlank()) {
                                        Toast.makeText(context, "Unable to load voice message", Toast.LENGTH_SHORT).show()
                                        return@ensureInlineMedia
                                    }
                                    runCatching {
                                        mediaPlayerState.value?.release()
                                        mediaPlayerState.value = MediaPlayer().apply {
                                            setDataSource(localPath)
                                            prepare()
                                            start()
                                            setOnCompletionListener {
                                                it.release()
                                                if (mediaPlayerState.value == it) mediaPlayerState.value = null
                                            }
                                        }
                                    }.onFailure {
                                        Toast.makeText(context, "Playback failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        Surface(
            tonalElevation = 3.dp,
            modifier = Modifier
                .fillMaxWidth()
                
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
         ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                replyingTo?.let { reply ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Replying to ${reply.sender}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF2E7D32)
                        )
                        Text(
                            text = reply.text,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                    TextButton(onClick = { replyingTo = null }) { Text("Cancel") }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                                Box {
                    TextButton(onClick = { showAttachMenu = true }) { Text("+") }
                    DropdownMenu(expanded = showAttachMenu, onDismissRequest = { showAttachMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Camera") },
                            onClick = {
                                showAttachMenu = false
                                if (!hasRemotePeers) {
                                    Toast.makeText(context, "No people are available to receive photos", Toast.LENGTH_SHORT).show()
                                } else {
                                    takeCameraPhotoLauncher.launch(null)
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Photo") },
                            onClick = {
                                showAttachMenu = false
                                if (!hasRemotePeers) {
                                    Toast.makeText(context, "No people are available to receive photos", Toast.LENGTH_SHORT).show()
                                } else {
                                    pickPhotoLauncher.launch(arrayOf("image/*"))
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("File") },
                            onClick = {
                                showAttachMenu = false
                                if (!hasRemotePeers) {
                                    Toast.makeText(context, "No people are available to receive files", Toast.LENGTH_SHORT).show()
                                } else {
                                    pickFileLauncher.launch(arrayOf("*/*"))
                                }
                            }
                        )
                    }
                }

                Button(onClick = {
                    if (isRecordingMessage) {
                        isRecordingMessage = false
                        val file = recorder.stop()
                        if (file == null || !file.exists() || file.length() <= 0L) {
                            Toast.makeText(context, "Recording failed. Try again.", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val duration = System.currentTimeMillis() - recordingStartedAt
                        if (duration < 500L) {
                            runCatching { file.delete() }
                            Toast.makeText(context, "Voice message too short", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        runCatching { voiceDraftFile?.delete() }
                        voiceDraftFile = file
                        voiceDraftDurationMs = duration
                    } else {
                        if (!hasRemotePeers) {
                            Toast.makeText(context, "No people are available to receive voice messages", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (!hasRecordPermission) {
                            requestRecordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            return@Button
                        }

                        runCatching { voiceDraftFile?.delete() }
                        voiceDraftFile = null
                        voiceDraftDurationMs = 0L

                        runCatching {
                            recorder.start(context)
                            isRecordingMessage = true
                            recordingStartedAt = System.currentTimeMillis()
                        }.onFailure {
                            isRecordingMessage = false
                            Toast.makeText(context, "Unable to start recording", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) {
                    Text(if (isRecordingMessage) "Stop" else "Record")
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 100.dp),
                    placeholder = { Text(if (selectedTarget.isBlank()) "Type a message" else "Message to $selectedTarget") },
                    minLines = 1,
                    maxLines = 3
                )

                Button(onClick = {
                    if (!hasRemotePeers) {
                        Toast.makeText(context, "No people are available to receive messages", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val text = input.trim()
                    if (text.isNotEmpty()) {
                        vm.sendMessage(
                            body = text,
                            targetDevice = selectedTarget,
                            replyToMessageKey = replyingTo?.messageKey.orEmpty(),
                            replyToSender = replyingTo?.sender.orEmpty(),
                            replyToBody = replyingTo?.text.orEmpty()
                        )
                        replyingTo = null
                        input = ""
                    }
                }) { Text("Send") }
            }

            voiceDraftFile?.let { draft ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Voice draft ${formatVoiceDuration(voiceDraftDurationMs)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall
                    )

                    TextButton(onClick = {
                        runCatching {
                            mediaPlayerState.value?.release()
                            mediaPlayerState.value = MediaPlayer().apply {
                                setDataSource(draft.absolutePath)
                                prepare()
                                start()
                                setOnCompletionListener {
                                    it.release()
                                    if (mediaPlayerState.value == it) mediaPlayerState.value = null
                                }
                            }
                        }.onFailure {
                            Toast.makeText(context, "Unable to play draft", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Play") }

                    TextButton(onClick = {
                        runCatching { draft.delete() }
                        voiceDraftFile = null
                        voiceDraftDurationMs = 0L
                    }) { Text("Retake") }

                    TextButton(onClick = {
                        if (!draft.exists() || draft.length() <= 0L) {
                            Toast.makeText(context, "Draft unavailable", Toast.LENGTH_SHORT).show()
                            voiceDraftFile = null
                            voiceDraftDurationMs = 0L
                            return@TextButton
                        }
                        vm.uploadFile(Uri.fromFile(draft), selectedTarget)
                        voiceDraftFile = null
                        voiceDraftDurationMs = 0L
                    }) { Text("Send") }
                }
            }
        }
    }
}

}
private fun saveCapturedBitmap(context: android.content.Context, bitmap: Bitmap): File? {
    return runCatching {
        val dir = File(context.cacheDir, "captured_photos").apply { mkdirs() }
        val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            out.flush()
        }
        file
    }.getOrNull()
}
private fun formatVoiceDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

@Composable
private fun UploadProgressPanel(uploads: List<TransferEntity>, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Uploading files", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            uploads.forEach { transfer ->
                val total = transfer.totalBytes
                val sent = transfer.transferredBytes.coerceAtLeast(0L)
                val progress = if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(transfer.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(
                        text = "${formatBytes(sent)} / ${if (total > 0L) formatBytes(total) else "..."}  |  ${transfer.speedBytesPerSecond} B/s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index += 1
    }
    return if (index == 0) {
        "${value.toLong()} ${units[index]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[index])
    }
}


@Composable
private fun RecipientChooser(peers: List<String>, selectedTarget: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text("Send to", style = MaterialTheme.typography.labelSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip("All", selectedTarget.isBlank()) { onSelect("") } }
            items(peers) { peer -> FilterChip(peer, selectedTarget == peer) { onSelect(peer) } }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(20.dp)) {
        TextButton(onClick = onClick) { Text(label) }
    }
}

@Composable
private fun ChatBubble(
    sender: String,
    receiver: String,
    body: String,
    outgoing: Boolean,
    replyToSender: String,
    replyToBody: String,
    reactionSummary: String,
    onLongPress: () -> Unit,
    onSwipeReply: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start) {
        Card(
            colors = CardDefaults.cardColors(containerColor = if (outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) }
                .pointerInput(Unit) {
                    var swiped = false
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, dragAmount ->
                            if (!swiped && abs(dragAmount) > 18f) {
                                onSwipeReply()
                                swiped = true
                            }
                        },
                        onDragEnd = { swiped = false },
                        onDragCancel = { swiped = false }
                    )
                }
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                val targetLabel = if (outgoing && receiver.isNotBlank()) "to $receiver" else ""
                Text(
                    listOf(sender, targetLabel).filter { it.isNotBlank() }.joinToString(" | "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (replyToSender.isNotBlank() || replyToBody.isNotBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0x33FFFFFF)),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                            Text(replyToSender.ifBlank { "Reply" }, style = MaterialTheme.typography.labelSmall)
                            Text(replyToBody, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
                Text(body)
                if (reactionSummary.isNotBlank()) Text(reactionSummary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun FileBubble(
    item: ChatItem.FileMessage,
    onSave: () -> Unit,
    onLoadInline: () -> Unit,
    onPlay: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (item.outgoing) Arrangement.End else Arrangement.Start) {
        Card(
            colors = CardDefaults.cardColors(containerColor = if (item.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                val targetLabel = if (item.outgoing && item.receiver.isNotBlank()) "to ${item.receiver}" else ""
                Text(
                    listOf(item.sender, targetLabel).filter { it.isNotBlank() }.joinToString(" | "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    item.isImage() -> {
                        Text("Photo", fontWeight = FontWeight.SemiBold)
                        InlineImagePreview(item = item, onLoadInline = onLoadInline)
                    }
                    item.isAudio() -> {
                        Text("Voice message", fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = onPlay) { Text("Play") }
                    }
                    else -> {
                        Text("File: ${item.fileName}", fontWeight = FontWeight.SemiBold)
                    }
                }

                Text("${item.sizeBytes} bytes", style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onSave) {
                        Text("Save")
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineImagePreview(item: ChatItem.FileMessage, onLoadInline: () -> Unit) {
    val bitmap = remember(item.storedPath) {
        val path = item.storedPath
        if (path.isBlank()) return@remember null
        val file = File(path)
        if (!file.exists()) return@remember null
        BitmapFactory.decodeFile(path)
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = item.fileName,
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .padding(top = 6.dp),
            contentScale = ContentScale.Crop
        )
    } else {
        TextButton(onClick = onLoadInline) { Text("Load preview") }
    }
}

private sealed class ChatItem {
    abstract val key: String
    abstract val timestamp: Long

    data class TextMessage(
        override val key: String,
        override val timestamp: Long,
        val messageKey: String,
        val sender: String,
        val receiver: String,
        val outgoing: Boolean,
        val text: String,
        val replyToMessageKey: String,
        val replyToSender: String,
        val replyToBody: String
    ) : ChatItem()

    data class FileMessage(
        override val key: String,
        override val timestamp: Long,
        val sender: String,
        val receiver: String,
        val fileId: String,
        val fileName: String,
        val mimeType: String,
        val storedPath: String,
        val sizeBytes: Long,
        val outgoing: Boolean
    ) : ChatItem() {
        fun isAudio(): Boolean {
            if (mimeType.startsWith("audio/", ignoreCase = true)) return true
            val lower = fileName.lowercase(Locale.US)
            return lower.endsWith(".m4a") || lower.endsWith(".aac") || lower.endsWith(".3gp") || lower.endsWith(".wav") || lower.endsWith(".mp3")
        }

        fun isImage(): Boolean {
            if (mimeType.startsWith("image/", ignoreCase = true)) return true
            val lower = fileName.lowercase(Locale.US)
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".gif")
        }

        fun hasLocalCopy(): Boolean {
            if (storedPath.isBlank()) return false
            val file = File(storedPath)
            return file.exists() && file.length() > 0L
        }

        fun shouldAutoInlineFetch(): Boolean {
            return (isImage() || isAudio()) && !hasLocalCopy()
        }
    }
}


