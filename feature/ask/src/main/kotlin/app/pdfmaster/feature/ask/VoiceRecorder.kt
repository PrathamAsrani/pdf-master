package app.pdfmaster.feature.ask

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * Records one spoken question as 16 kHz mono 16-bit WAV — what speech models
 * are trained on, and small: a minute is under 2 MB.
 *
 * [record] runs until [stop] is called, the coroutine is cancelled, or
 * [MAX_SECONDS] pass, and returns the WAV bytes.
 */
internal class VoiceRecorder {

    @Volatile private var recording = false

    @SuppressLint("MissingPermission") // Checked by the screen before it calls this.
    suspend fun record(): ByteArray = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2,
        )
        val pcm = ByteArrayOutputStream()
        val buffer = ByteArray(minBuffer)
        recording = true
        try {
            recorder.startRecording()
            while (recording && coroutineContext.isActive && pcm.size() < RATE * 2 * MAX_SECONDS) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) pcm.write(buffer, 0, read)
            }
        } finally {
            recording = false
            runCatching { recorder.stop() }
            recorder.release()
        }
        wav(pcm.toByteArray())
    }

    fun stop() {
        recording = false
    }

    private fun wav(pcm: ByteArray): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.size)
        }
        return header.array() + pcm
    }

    companion object {
        const val RATE = 16_000
        const val MAX_SECONDS = 60
        /** Shorter than this is a tap, not a question. */
        const val MIN_BYTES = 44 + RATE * 2 / 2
    }
}
