package ru.nsu.vrmp.shaman.sensors

/**
 * Snapshot of actual IMU sampling frequencies (computed from `SensorEvent.timestamp`)
 * and event counters across raw channels and the synchronized [ImuFrame] stream.
 */
data class ImuRateSnapshot(
    val syncedHz: Double? = null,
    val syncedPeriodMs: Double? = null,
    val linearAccHz: Double? = null,
    val gyroHz: Double? = null,
    val rotationHz: Double? = null,
    val syncedFrameCount: Long = 0L,
    val linearAccCount: Long = 0L,
    val gyroCount: Long = 0L,
    val rotationCount: Long = 0L,
)

/**
 * Computes actual sampling rate (Hz) over a sliding timestamp window without wall-clock calls.
 */
class SensorRateTracker(
    private val windowNanos: Long = DEFAULT_WINDOW_NANOS,
    private val staleTimeoutNanos: Long = DEFAULT_STALE_TIMEOUT_NANOS,
) {
    init {
        require(windowNanos > 0L) { "windowNanos must be > 0, got $windowNanos" }
        require(staleTimeoutNanos >= windowNanos) {
            "staleTimeoutNanos ($staleTimeoutNanos) must be >= windowNanos ($windowNanos)"
        }
    }

    private val timestamps = ArrayDeque<Long>()
    private var totalCount = 0L

    fun record(tNanos: Long) {
        val last = timestamps.lastOrNull()
        if (last != null && tNanos <= last) {
            if (tNanos == last) {
                totalCount += 1
            }
            return
        }
        totalCount += 1
        timestamps.addLast(tNanos)
        val cutoff = tNanos - windowNanos
        while (timestamps.size > 2 && timestamps.first() < cutoff) {
            timestamps.removeFirst()
        }
    }

    fun count(): Long = totalCount

    fun rateHz(referenceNanos: Long = timestamps.lastOrNull() ?: 0L): Double? {
        if (timestamps.size < 2) return null
        val newest = timestamps.last()
        if (referenceNanos - newest > staleTimeoutNanos) return 0.0
        val spanNanos = newest - timestamps.first()
        if (spanNanos <= 0L) return null
        return (timestamps.size - 1) * NANOS_PER_SEC / spanNanos.toDouble()
    }

    fun reset() {
        timestamps.clear()
        totalCount = 0L
    }

    companion object {
        const val DEFAULT_WINDOW_NANOS: Long = 1_000_000_000L
        const val DEFAULT_STALE_TIMEOUT_NANOS: Long = 1_500_000_000L
        private const val NANOS_PER_SEC = 1_000_000_000.0
    }
}

/**
 * Tracks actual rates for each raw IMU channel and the synchronized [ImuFrame] stream.
 */
class ImuMetricsTracker(
    windowNanos: Long = SensorRateTracker.DEFAULT_WINDOW_NANOS,
    staleTimeoutNanos: Long = SensorRateTracker.DEFAULT_STALE_TIMEOUT_NANOS,
) {
    private val rawTrackers = ImuSensorType.entries.associateWith {
        SensorRateTracker(windowNanos, staleTimeoutNanos)
    }
    private val syncedTracker = SensorRateTracker(windowNanos, staleTimeoutNanos)

    fun recordRaw(sensorType: ImuSensorType, tNanos: Long) {
        rawTrackers.getValue(sensorType).record(tNanos)
    }

    fun recordSyncedFrame(tNanos: Long) {
        syncedTracker.record(tNanos)
    }

    fun snapshot(referenceNanos: Long): ImuRateSnapshot {
        val syncedHz = syncedTracker.rateHz(referenceNanos)
        val syncedPeriodMs = if (syncedHz != null && syncedHz > 0.0) 1000.0 / syncedHz else null
        return ImuRateSnapshot(
            syncedHz = syncedHz,
            syncedPeriodMs = syncedPeriodMs,
            linearAccHz = rawTrackers.getValue(ImuSensorType.LINEAR_ACCELERATION).rateHz(referenceNanos),
            gyroHz = rawTrackers.getValue(ImuSensorType.GYROSCOPE).rateHz(referenceNanos),
            rotationHz = rawTrackers.getValue(ImuSensorType.GAME_ROTATION_VECTOR).rateHz(referenceNanos),
            syncedFrameCount = syncedTracker.count(),
            linearAccCount = rawTrackers.getValue(ImuSensorType.LINEAR_ACCELERATION).count(),
            gyroCount = rawTrackers.getValue(ImuSensorType.GYROSCOPE).count(),
            rotationCount = rawTrackers.getValue(ImuSensorType.GAME_ROTATION_VECTOR).count(),
        )
    }

    fun reset() {
        rawTrackers.values.forEach(SensorRateTracker::reset)
        syncedTracker.reset()
    }
}
