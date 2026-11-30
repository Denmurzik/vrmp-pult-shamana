package ru.nsu.vrmp.shaman.sensors

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import ru.nsu.vrmp.shaman.core.game.FogBreathDetector

internal object AndroidFogMicrophone {
    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    suspend fun awaitBreath(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return@withContext false

        val sampleRate = FogBreathDetector.SAMPLE_RATE_HZ
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val bufferBytes = AudioRecord.getMinBufferSize(sampleRate, channel, encoding)
        if (bufferBytes <= 0) return@withContext false

        val recorder = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(channel)
                        .setEncoding(encoding)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(bufferBytes, sampleRate * Short.SIZE_BYTES / 10))
                .build()
        }.getOrNull() ?: return@withContext false

        try {
            val started = runCatching { recorder.startRecording() }.isSuccess
            if (!started || recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                return@withContext false
            }

            val detector = FogBreathDetector()
            val samples = ShortArray(sampleRate / 50)
            var count = 0
            while (count >= 0) {
                ensureActive()
                count = recorder.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                if (count == 0) delay(10L)
                if (count > 0 && detector.accept(samples, count)) return@withContext true
            }
            false
        } finally {
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            }
            recorder.release()
        }
    }
}
