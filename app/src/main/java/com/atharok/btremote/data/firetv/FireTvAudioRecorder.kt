package com.atharok.btremote.data.firetv

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException

class FireTvAudioRecorder : FireTvPcmSource {

    @SuppressLint("MissingPermission")
    override suspend fun streamPcm(onChunk: suspend (ByteArray) -> Unit) = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(
            FireTvClient.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            throw IOException("AudioRecord buffer size unavailable ($minBuffer)")
        }

        val bufferSize = maxOf(minBuffer, FireTvClient.CHUNK_BYTES * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            FireTvClient.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IOException("Failed to initialize microphone AudioRecord")
        }

        val buffer = ByteArray(FireTvClient.CHUNK_BYTES)
        try {
            recorder.startRecording()
            while (currentCoroutineContext().isActive) {
                val bytesRead = recorder.read(buffer, 0, buffer.size)
                if (bytesRead > 0) {
                    onChunk(buffer.copyOf(bytesRead))
                } else if (bytesRead < 0) {
                    throw IOException("AudioRecord read error: $bytesRead")
                }
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
