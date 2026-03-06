package com.example.localshare.service

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.UUID

class WalkieTalkieRecorder {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    fun start(context: Context): File {
        stopInternal()

        val dir = File(context.cacheDir, "ptt_audio").apply { mkdirs() }
        val file = File(dir, "ptt_${UUID.randomUUID()}.m4a")

        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        mediaRecorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioEncodingBitRate(128000)
            setAudioSamplingRate(44100)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }

        recorder = mediaRecorder
        outputFile = file
        return file
    }

    fun stop(): File? {
        val out = outputFile
        runCatching { recorder?.stop() }
        stopInternal()
        return out?.takeIf { it.exists() && it.length() > 0L }
    }

    fun cancel() {
        val out = outputFile
        stopInternal()
        runCatching { out?.delete() }
    }

    private fun stopInternal() {
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        outputFile = null
    }
}
