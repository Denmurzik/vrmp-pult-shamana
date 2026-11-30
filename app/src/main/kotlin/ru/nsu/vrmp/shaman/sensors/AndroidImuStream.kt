package ru.nsu.vrmp.shaman.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared Android IMU stream subscribing to `TYPE_LINEAR_ACCELERATION`, `TYPE_GYROSCOPE`,
 * and `TYPE_GAME_ROTATION_VECTOR` (`SENSOR_DELAY_GAME` or faster) and synchronizing events
 * into [ImuFrame] by `SensorEvent.timestamp` on a dedicated sensor [HandlerThread].
 */
class AndroidImuStream(
    context: Context,
    initialRate: ImuSamplingRate = ImuSamplingRate.GAME,
) : ImuStream, SensorEventListener {

    private val sensorManager = context.applicationContext.getSystemService(SensorManager::class.java)
    private val accSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val rotSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val lock = Any()
    private val engine = ImuTelemetryEngine()
    private val listeners = CopyOnWriteArrayList<(ImuFrame) -> Unit>()

    private var handlerThread: HandlerThread? = null
    private var listening = false

    @Volatile
    override var samplingRate: ImuSamplingRate = initialRate
        private set

    override fun availability(): ImuSensorAvailability = ImuSensorAvailability(
        hasLinearAcceleration = accSensor != null,
        hasGyroscope = gyroSensor != null,
        hasGameRotationVector = rotSensor != null,
    )

    fun addListener(listener: (ImuFrame) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (ImuFrame) -> Unit) {
        listeners.remove(listener)
    }

    override fun start() {
        val sm = sensorManager ?: return
        var failedThread: HandlerThread? = null
        synchronized(lock) {
            if (listening) return
            val thread = HandlerThread("ShamanImuStream").apply { start() }
            val handler = Handler(thread.looper)
            engine.reset()
            handlerThread = thread
            listening = true
            if (!registerWithFallbackLocked(sm, samplingRate, handler)) {
                listening = false
                handlerThread = null
                failedThread = thread
            }
        }
        failedThread?.quitSafely()
    }

    override fun stop() {
        val tail: List<ImuFrame>
        val threadToQuit: HandlerThread?
        synchronized(lock) {
            if (!listening) return
            listening = false
            sensorManager?.unregisterListener(this)
            tail = engine.flush()
            threadToQuit = handlerThread
            handlerThread = null
        }
        threadToQuit?.quitSafely()
        dispatchFrames(tail)
    }

    override fun setSamplingRate(rate: ImuSamplingRate) {
        val sm = sensorManager
        var oldThread: HandlerThread? = null
        var failedThread: HandlerThread? = null
        synchronized(lock) {
            if (samplingRate == rate) return
            samplingRate = rate
            engine.reset()
            if (listening && sm != null) {
                sm.unregisterListener(this)
                oldThread = handlerThread
                val freshThread = HandlerThread("ShamanImuStream").apply { start() }
                handlerThread = freshThread
                if (!registerWithFallbackLocked(sm, rate, Handler(freshThread.looper))) {
                    listening = false
                    handlerThread = null
                    failedThread = freshThread
                }
            }
        }
        oldThread?.quitSafely()
        failedThread?.quitSafely()
    }

    override fun clearHistory() {
        synchronized(lock) {
            engine.reset()
        }
    }

    override fun snapshot(referenceNanos: Long): ImuStreamSnapshot = synchronized(lock) {
        engine.snapshot(
            referenceNanos = referenceNanos,
            availability = availability(),
            samplingRate = samplingRate,
            isListening = listening,
        )
    }

    override fun currentRotation(): Quat = synchronized(lock) {
        engine.currentRotation()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val emitted = synchronized(lock) {
            if (!listening || handlerThread !== Thread.currentThread()) return
            when (event.sensor.type) {
                Sensor.TYPE_LINEAR_ACCELERATION -> {
                    if (event.values.size < 3) return
                    engine.onLinearAcceleration(
                        tNanos = event.timestamp,
                        value = Vec3(
                            event.values[0].toDouble(),
                            event.values[1].toDouble(),
                            event.values[2].toDouble(),
                        ),
                    )
                }

                Sensor.TYPE_GYROSCOPE -> {
                    if (event.values.size < 3) return
                    engine.onGyroscope(
                        tNanos = event.timestamp,
                        value = Vec3(
                            event.values[0].toDouble(),
                            event.values[1].toDouble(),
                            event.values[2].toDouble(),
                        ),
                    )
                }

                Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    if (event.values.size < 3) return
                    val q = FloatArray(4)
                    SensorManager.getQuaternionFromVector(q, event.values)
                    engine.onRotation(
                        tNanos = event.timestamp,
                        value = Quat(
                            w = q[0].toDouble(),
                            x = q[1].toDouble(),
                            y = q[2].toDouble(),
                            z = q[3].toDouble(),
                        ).normalized(),
                    )
                }

                else -> emptyList()
            }
        }
        dispatchFrames(emitted)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun registerWithFallbackLocked(
        sm: SensorManager,
        rate: ImuSamplingRate,
        handler: Handler,
    ): Boolean {
        try {
            registerSensorsLocked(sm, rate.toAndroidDelay(), handler)
            return true
        } catch (_: SecurityException) {
            sm.unregisterListener(this)
            if (rate == ImuSamplingRate.GAME) return false
            samplingRate = ImuSamplingRate.GAME
            return try {
                registerSensorsLocked(sm, ImuSamplingRate.GAME.toAndroidDelay(), handler)
                true
            } catch (_: SecurityException) {
                sm.unregisterListener(this)
                false
            }
        }
    }

    private fun registerSensorsLocked(sm: SensorManager, delay: Int, handler: Handler) {
        accSensor?.let { sm.registerListener(this, it, delay, handler) }
        gyroSensor?.let { sm.registerListener(this, it, delay, handler) }
        rotSensor?.let { sm.registerListener(this, it, delay, handler) }
    }

    private fun dispatchFrames(frames: List<ImuFrame>) {
        if (frames.isEmpty() || listeners.isEmpty()) return
        for (frame in frames) {
            for (listener in listeners) {
                listener(frame)
            }
        }
    }

    private fun ImuSamplingRate.toAndroidDelay(): Int = when (this) {
        ImuSamplingRate.GAME -> SensorManager.SENSOR_DELAY_GAME
        ImuSamplingRate.FASTEST -> SensorManager.SENSOR_DELAY_FASTEST
    }
}
