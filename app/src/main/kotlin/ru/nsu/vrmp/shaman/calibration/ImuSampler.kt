package ru.nsu.vrmp.shaman.calibration

import android.content.Context
import android.os.Handler
import android.os.Looper
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.sensors.AndroidImuStream
import ru.nsu.vrmp.shaman.sensors.ImuSamplingRate

/**
 * Calibration and dataset adapter backed by the shared [AndroidImuStream], delivering
 * timestamp-synchronized [ImuFrame]s safely on the main thread.
 */
class ImuSampler(
    context: Context,
    samplingRate: ImuSamplingRate = ImuSamplingRate.GAME,
) {
    private val stream = AndroidImuStream(context, initialRate = samplingRate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recordLock = Any()

    private var recording = false
    private val recorded = mutableListOf<ImuFrame>()

    /** Optional live frame callback invoked on the main thread (e.g. dataset mode). */
    @Volatile
    var onImuFrame: ((ImuFrame) -> Unit)? = null

    val hasMotionSensors: Boolean
        get() = stream.availability().allAvailable

    private val frameListener: (ImuFrame) -> Unit = { frame ->
        synchronized(recordLock) {
            if (recording) {
                recorded += frame
            }
        }
        if (onImuFrame != null) {
            mainHandler.post { onImuFrame?.invoke(frame) }
        }
    }

    fun startListening() {
        stream.addListener(frameListener)
        stream.start()
    }

    fun stopListening() {
        stream.stop()
        stream.removeListener(frameListener)
    }

    fun currentRotation(): Quat = stream.currentRotation()

    fun beginRecording() {
        synchronized(recordLock) {
            recorded.clear()
            recording = true
        }
    }

    fun finishRecording(): List<ImuFrame> = synchronized(recordLock) {
        recording = false
        recorded.toList()
    }
}
