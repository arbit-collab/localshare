package com.example.localshare.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveCallEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var captureJob: Job? = null
    private var playbackJob: Job? = null

    private val playbackLock = Any()
    private val playbackQueue = ArrayDeque<ByteArray>()

    private var audioManager: AudioManager? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeaker: Boolean = false

    private val sampleRate = 16_000
    private val channelIn = AudioFormat.CHANNEL_IN_MONO
    private val channelOut = AudioFormat.CHANNEL_OUT_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT

    // 24 x 20ms ~= 480ms max buffered audio before we start dropping old chunks.
    private val maxQueuedChunks = 24

    fun startCapture(context: Context, onChunk: (ByteArray) -> Unit) {
        stopCapture()
        enterCallAudioMode(context)

        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelIn, encoding).coerceAtLeast(2048)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            channelIn,
            encoding,
            minBuffer
        )

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            leaveCallAudioMode()
            return
        }

        audioRecord = record
        record.startRecording()

        captureJob = scope.launch {
            val chunk = ByteArray(640)
            while (isActive) {
                val read = runCatching { record.read(chunk, 0, chunk.size) }.getOrDefault(-1)
                if (read > 0) {
                    onChunk(if (read == chunk.size) chunk.copyOf() else chunk.copyOf(read))
                } else {
                    delay(10)
                }
            }
        }
    }

    fun stopCapture() {
        captureJob?.cancel()
        captureJob = null

        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        leaveCallAudioMode()
    }

    fun playChunk(chunk: ByteArray) {
        if (chunk.isEmpty()) return

        synchronized(playbackLock) {
            while (playbackQueue.size >= maxQueuedChunks) {
                playbackQueue.removeFirstOrNull()
            }
            playbackQueue.addLast(chunk.copyOf())
        }

        startPlaybackLoop()
    }

    fun stopCall() {
        stopCapture()

        synchronized(playbackLock) {
            playbackQueue.clear()
        }

        playbackJob?.cancel()
        playbackJob = null

        runCatching { audioTrack?.pause() }
        runCatching { audioTrack?.flush() }
    }

    fun release() {
        stopCall()
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
        scope.cancel()
    }

    private fun startPlaybackLoop() {
        if (playbackJob?.isActive == true) return

        playbackJob = scope.launch {
            while (isActive) {
                val next = synchronized(playbackLock) {
                    if (playbackQueue.isEmpty()) null else playbackQueue.removeFirst()
                }

                if (next == null) {
                    delay(8)
                    continue
                }

                val track = runCatching { ensureTrack() }.getOrNull() ?: continue
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track.play() }
                }

                var offset = 0
                while (offset < next.size && isActive) {
                    val written = runCatching {
                        track.write(next, offset, next.size - offset, AudioTrack.WRITE_BLOCKING)
                    }.getOrDefault(-1)
                    if (written <= 0) break
                    offset += written
                }
            }
        }
    }

    private fun ensureTrack(): AudioTrack {
        audioTrack?.let {
            if (it.state == AudioTrack.STATE_INITIALIZED) return it
            runCatching { it.release() }
            audioTrack = null
        }

        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelOut, encoding).coerceAtLeast(4096)
        val track = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(encoding)
                .setChannelMask(channelOut)
                .build(),
            minBuffer,
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )

        audioTrack = track
        return track
    }

    private fun enterCallAudioMode(context: Context) {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        previousMode = am.mode
        previousSpeaker = am.isSpeakerphoneOn

        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true
    }

    private fun leaveCallAudioMode() {
        val am = audioManager ?: return
        runCatching {
            am.mode = previousMode
            am.isSpeakerphoneOn = previousSpeaker
        }
        audioManager = null
    }
}
