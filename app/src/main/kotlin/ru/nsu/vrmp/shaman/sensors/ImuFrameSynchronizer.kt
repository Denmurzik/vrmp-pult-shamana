package ru.nsu.vrmp.shaman.sensors

import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.math.Quat
import ru.nsu.vrmp.shaman.core.math.Vec3
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Logical IMU sensors subscribed on Android. */
enum class ImuSensorType {
    LINEAR_ACCELERATION,
    GYROSCOPE,
    GAME_ROTATION_VECTOR,
}

/** Tuning parameters for timestamp-based [ImuFrameSynchronizer]. */
data class SynchronizerConfig(
    /** Maximum gap between bracketing samples for linear/SLERP interpolation. */
    val maxInterpolationGapNanos: Long = 200_000_000L,
    /** Maximum skew allowed when clamping an anchor to a leading/trailing sample. */
    val maxExtrapolationGapNanos: Long = 40_000_000L,
    /** Maximum time an anchor waits for another channel before falling back to hold. */
    val maxSyncWaitNanos: Long = 50_000_000L,
    /** Maximum age of a held sample when a lagging channel exceeds [maxSyncWaitNanos]. */
    val maxStaleHoldNanos: Long = 200_000_000L,
    /** Safety cap on buffered samples per channel. */
    val maxBufferSamples: Int = 512,
) {
    init {
        require(maxInterpolationGapNanos > 0L) {
            "maxInterpolationGapNanos must be > 0, got $maxInterpolationGapNanos"
        }
        require(maxExtrapolationGapNanos >= 0L) {
            "maxExtrapolationGapNanos must be >= 0, got $maxExtrapolationGapNanos"
        }
        require(maxSyncWaitNanos > 0L) {
            "maxSyncWaitNanos must be > 0, got $maxSyncWaitNanos"
        }
        require(maxStaleHoldNanos >= 0L) {
            "maxStaleHoldNanos must be >= 0, got $maxStaleHoldNanos"
        }
        require(maxBufferSamples >= 2) {
            "maxBufferSamples must be >= 2, got $maxBufferSamples"
        }
    }
}

/**
 * Pure Kotlin/JVM synchronizer that aligns asynchronous Android IMU events
 * (`TYPE_LINEAR_ACCELERATION`, `TYPE_GYROSCOPE`, `TYPE_GAME_ROTATION_VECTOR`)
 * by `SensorEvent.timestamp` into strictly ordered [ImuFrame]s.
 *
 * Uses `LINEAR_ACCELERATION` timestamps as frame anchors, waiting briefly when other
 * channels have not yet reached the anchor timestamp, and interpolating (`lerp` for gyro,
 * shortest-path `slerp` for rotation) when sampling rates or phases differ.
 */
class ImuFrameSynchronizer(
    private val config: SynchronizerConfig = SynchronizerConfig(),
) {
    private data class Stamped<T>(val tNanos: Long, val value: T)

    private sealed interface LookupResult<out T> {
        data class Ready<T>(val value: T) : LookupResult<T>
        data object Wait : LookupResult<Nothing>
        data object DropAnchor : LookupResult<Nothing>
    }

    private class ChannelBuffer<T> {
        val samples = ArrayDeque<Stamped<T>>()
        var lastNanos: Long? = null
            private set

        fun append(tNanos: Long, value: T, maxSamples: Int): Boolean {
            val prev = lastNanos
            if (prev != null && tNanos <= prev) return false
            lastNanos = tNanos
            samples.addLast(Stamped(tNanos, value))
            while (samples.size > maxSamples) {
                samples.removeFirst()
            }
            return true
        }

        fun pruneBefore(minAnchorNanos: Long) {
            // Keep at most one sample <= minAnchorNanos to preserve interpolation brackets.
            while (samples.size >= 2 && samples[1].tNanos <= minAnchorNanos) {
                samples.removeFirst()
            }
        }

        fun clear() {
            samples.clear()
            lastNanos = null
        }

        fun resolve(
            anchorNanos: Long,
            latestStreamNanos: Long,
            flushMode: Boolean,
            config: SynchronizerConfig,
            interpolate: (T, T, Double) -> T,
        ): LookupResult<T> {
            if (samples.isEmpty()) {
                return LookupResult.Wait
            }

            val first = samples.first()
            val last = samples.last()

            if (anchorNanos < first.tNanos) {
                val leadGap = first.tNanos - anchorNanos
                return if (leadGap <= config.maxExtrapolationGapNanos) {
                    LookupResult.Ready(first.value)
                } else {
                    LookupResult.DropAnchor
                }
            }

            if (anchorNanos <= last.tNanos) {
                return resolveBracketed(anchorNanos, config, interpolate)
            }

            // Channel has not reached anchorNanos yet.
            if (!flushMode && latestStreamNanos - anchorNanos <= config.maxSyncWaitNanos) {
                return LookupResult.Wait
            }

            val lag = anchorNanos - last.tNanos
            val allowedHold = if (flushMode) config.maxExtrapolationGapNanos else config.maxStaleHoldNanos
            return if (lag <= allowedHold) {
                LookupResult.Ready(last.value)
            } else if (flushMode) {
                LookupResult.Wait
            } else {
                LookupResult.DropAnchor
            }
        }

        private fun resolveBracketed(
            anchorNanos: Long,
            config: SynchronizerConfig,
            interpolate: (T, T, Double) -> T,
        ): LookupResult<T> {
            var before = samples.first()
            for (sample in samples) {
                if (sample.tNanos == anchorNanos) {
                    return LookupResult.Ready(sample.value)
                }
                if (sample.tNanos < anchorNanos) {
                    before = sample
                } else {
                    val after = sample
                    val span = after.tNanos - before.tNanos
                    return if (span <= config.maxInterpolationGapNanos) {
                        val alpha = (anchorNanos - before.tNanos).toDouble() / span.toDouble()
                        LookupResult.Ready(interpolate(before.value, after.value, alpha))
                    } else {
                        val dBefore = anchorNanos - before.tNanos
                        val dAfter = after.tNanos - anchorNanos
                        if (min(dBefore, dAfter) <= config.maxExtrapolationGapNanos) {
                            LookupResult.Ready(if (dBefore <= dAfter) before.value else after.value)
                        } else {
                            LookupResult.DropAnchor
                        }
                    }
                }
            }
            return LookupResult.Ready(samples.last().value)
        }
    }

    private val accAnchors = ChannelBuffer<Vec3>()
    private val gyroBuffer = ChannelBuffer<Vec3>()
    private val rotBuffer = ChannelBuffer<Quat>()

    private var latestStreamNanos = Long.MIN_VALUE
    private var lastEmittedNanos: Long? = null

    fun onLinearAcceleration(tNanos: Long, value: Vec3): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        if (!accAnchors.append(tNanos, value, config.maxBufferSamples)) return emptyList()
        if (tNanos > latestStreamNanos) latestStreamNanos = tNanos
        return drain(flushMode = false)
    }

    fun onGyroscope(tNanos: Long, value: Vec3): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        if (!gyroBuffer.append(tNanos, value, config.maxBufferSamples)) return emptyList()
        if (tNanos > latestStreamNanos) latestStreamNanos = tNanos
        return drain(flushMode = false)
    }

    fun onRotation(tNanos: Long, value: Quat): List<ImuFrame> {
        if (!value.isFinite()) return emptyList()
        val unit = value.normalized()
        if (!rotBuffer.append(tNanos, unit, config.maxBufferSamples)) return emptyList()
        if (tNanos > latestStreamNanos) latestStreamNanos = tNanos
        return drain(flushMode = false)
    }

    /** Latest accepted rotation sample, independent of the acceleration timestamps. */
    internal fun currentRotation(): Quat = rotBuffer.samples.lastOrNull()?.value ?: Quat.IDENTITY

    /** Flushes trailing buffered anchor frames whose channels are within extrapolation tolerance. */
    fun flush(): List<ImuFrame> = drain(flushMode = true)

    fun reset() {
        accAnchors.clear()
        gyroBuffer.clear()
        rotBuffer.clear()
        latestStreamNanos = Long.MIN_VALUE
        lastEmittedNanos = null
    }

    private fun drain(flushMode: Boolean): List<ImuFrame> {
        if (accAnchors.samples.isEmpty()) return emptyList()
        val emitted = mutableListOf<ImuFrame>()

        while (accAnchors.samples.isNotEmpty()) {
            val anchor = accAnchors.samples.first()
            val gyroRes = gyroBuffer.resolve(
                anchorNanos = anchor.tNanos,
                latestStreamNanos = latestStreamNanos,
                flushMode = flushMode,
                config = config,
                interpolate = ::lerpVec3,
            )
            val rotRes = rotBuffer.resolve(
                anchorNanos = anchor.tNanos,
                latestStreamNanos = latestStreamNanos,
                flushMode = flushMode,
                config = config,
                interpolate = ::slerpQuat,
            )

            when {
                gyroRes is LookupResult.DropAnchor || rotRes is LookupResult.DropAnchor -> {
                    accAnchors.samples.removeFirst()
                }

                gyroRes is LookupResult.Ready && rotRes is LookupResult.Ready -> {
                    accAnchors.samples.removeFirst()
                    val prevOut = lastEmittedNanos
                    if (prevOut == null || anchor.tNanos > prevOut) {
                        lastEmittedNanos = anchor.tNanos
                        emitted += ImuFrame(
                            tNanos = anchor.tNanos,
                            linAcc = anchor.value,
                            gyro = gyroRes.value,
                            rotation = rotRes.value,
                        )
                    }
                }

                else -> break
            }
        }

        val pruneTarget = accAnchors.samples.firstOrNull()?.tNanos ?: lastEmittedNanos
        if (pruneTarget != null) {
            gyroBuffer.pruneBefore(pruneTarget)
            rotBuffer.pruneBefore(pruneTarget)
        }
        return emitted
    }

    private fun lerpVec3(a: Vec3, b: Vec3, alpha: Double): Vec3 = Vec3(
        x = a.x + (b.x - a.x) * alpha,
        y = a.y + (b.y - a.y) * alpha,
        z = a.z + (b.z - a.z) * alpha,
    )

    private fun slerpQuat(a: Quat, b: Quat, alpha: Double): Quat {
        var dot = a.w * b.w + a.x * b.x + a.y * b.y + a.z * b.z
        val target = if (dot < 0.0) {
            dot = -dot
            Quat(-b.w, -b.x, -b.y, -b.z)
        } else {
            b
        }
        if (dot > 0.9995) {
            return Quat(
                w = a.w + (target.w - a.w) * alpha,
                x = a.x + (target.x - a.x) * alpha,
                y = a.y + (target.y - a.y) * alpha,
                z = a.z + (target.z - a.z) * alpha,
            ).normalized()
        }
        val theta0 = acos(dot.coerceIn(-1.0, 1.0))
        val sinTheta0 = sin(theta0)
        val theta = theta0 * alpha
        val sinTheta = sin(theta)
        val s0 = cos(theta) - dot * sinTheta / sinTheta0
        val s1 = sinTheta / sinTheta0
        return Quat(
            w = a.w * s0 + target.w * s1,
            x = a.x * s0 + target.x * s1,
            y = a.y * s0 + target.y * s1,
            z = a.z * s0 + target.z * s1,
        ).normalized()
    }

    private fun Vec3.isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
    private fun Quat.isFinite(): Boolean =
        w.isFinite() && x.isFinite() && y.isFinite() && z.isFinite()
}
