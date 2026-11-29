package ru.nsu.vrmp.shaman.sensors

import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3

/** Sampling delay presets (`SENSOR_DELAY_GAME` or faster). */
enum class ImuSamplingRate(val labelRu: String) {
    GAME("GAME (~50 Гц)"),
    FASTEST("FASTEST (макс.)"),
}

/** Availability flags for the three required Android motion sensors. */
data class ImuSensorAvailability(
    val hasLinearAcceleration: Boolean,
    val hasGyroscope: Boolean,
    val hasGameRotationVector: Boolean,
) {
    val allAvailable: Boolean
        get() = hasLinearAcceleration && hasGyroscope && hasGameRotationVector
}

/** Point-in-time snapshot of the synchronized IMU stream for UI and diagnostics. */
data class ImuStreamSnapshot(
    val frames: List<ImuFrame>,
    val rates: ImuRateSnapshot,
    val latestFrame: ImuFrame?,
    val availability: ImuSensorAvailability,
    val samplingRate: ImuSamplingRate,
    val isListening: Boolean,
)

/** Abstraction over the shared IMU stream so UI controllers stay unit-testable on JVM. */
interface ImuStream {
    val samplingRate: ImuSamplingRate
    fun availability(): ImuSensorAvailability
    fun start()
    fun stop()
    fun setSamplingRate(rate: ImuSamplingRate)
    fun clearHistory()
    fun snapshot(referenceNanos: Long): ImuStreamSnapshot
    fun currentRotation(): Quat
}

/**
 * Pure-Kotlin IMU telemetry pipeline combining timestamp synchronization,
 * per-channel/synced frequency estimation, and bounded live signal history.
 */
class ImuTelemetryEngine(
    syncConfig: SynchronizerConfig = SynchronizerConfig(),
    rateWindowNanos: Long = SensorRateTracker.DEFAULT_WINDOW_NANOS,
    rateStaleTimeoutNanos: Long = SensorRateTracker.DEFAULT_STALE_TIMEOUT_NANOS,
    signalWindowNanos: Long = ImuSignalBuffer.DEFAULT_WINDOW_NANOS,
    signalMaxSamples: Int = ImuSignalBuffer.DEFAULT_MAX_SAMPLES,
) {
    private val synchronizer = ImuFrameSynchronizer(syncConfig)
    private val metrics = ImuMetricsTracker(rateWindowNanos, rateStaleTimeoutNanos)
    private val signalBuffer = ImuSignalBuffer(signalWindowNanos, signalMaxSamples)
    private var latestFrame: ImuFrame? = null
    private var latestRotation: Quat = Quat.IDENTITY

    fun onLinearAcceleration(tNanos: Long, value: Vec3): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        metrics.recordRaw(ImuSensorType.LINEAR_ACCELERATION, tNanos)
        return recordEmitted(synchronizer.onLinearAcceleration(tNanos, value))
    }

    fun onGyroscope(tNanos: Long, value: Vec3): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        metrics.recordRaw(ImuSensorType.GYROSCOPE, tNanos)
        return recordEmitted(synchronizer.onGyroscope(tNanos, value))
    }

    fun onRotation(tNanos: Long, value: Quat): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        val unit = value.normalized()
        latestRotation = unit
        metrics.recordRaw(ImuSensorType.GAME_ROTATION_VECTOR, tNanos)
        return recordEmitted(synchronizer.onRotation(tNanos, unit))
    }

    fun flush(): List<ImuFrame> = recordEmitted(synchronizer.flush())

    fun snapshot(
        referenceNanos: Long,
        availability: ImuSensorAvailability,
        samplingRate: ImuSamplingRate,
        isListening: Boolean,
    ): ImuStreamSnapshot = ImuStreamSnapshot(
        frames = signalBuffer.snapshot(),
        rates = metrics.snapshot(referenceNanos),
        latestFrame = latestFrame,
        availability = availability,
        samplingRate = samplingRate,
        isListening = isListening,
    )

    fun currentRotation(): Quat = latestRotation

    fun reset() {
        synchronizer.reset()
        metrics.reset()
        signalBuffer.clear()
        latestFrame = null
        latestRotation = Quat.IDENTITY
    }

    private fun recordEmitted(emitted: List<ImuFrame>): List<ImuFrame> {
        for (frame in emitted) {
            metrics.recordSyncedFrame(frame.tNanos)
            signalBuffer.append(frame)
            latestFrame = frame
            latestRotation = frame.rotation
        }
        return emitted
    }

    private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
    private fun Quat.isFinite(): Boolean =
        w.isFinite() && x.isFinite() && y.isFinite() && z.isFinite()
}
