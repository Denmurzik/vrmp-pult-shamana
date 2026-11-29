package ru.nsu.vrmp.shaman.sensors

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.orientation.HeadingTracker

data class SensorsUiState(
    val frames: List<ImuFrame> = emptyList(),
    val rates: ImuRateSnapshot = ImuRateSnapshot(),
    val latestFrame: ImuFrame? = null,
    val relativeYawDeg: Double = 0.0,
    val availability: ImuSensorAvailability = ImuSensorAvailability(
        hasLinearAcceleration = true,
        hasGyroscope = true,
        hasGameRotationVector = true,
    ),
    val samplingRate: ImuSamplingRate = ImuSamplingRate.GAME,
    val isPaused: Boolean = false,
    val isListening: Boolean = false,
)

/**
 * Coordinates [ImuStream] and `:core` [HeadingTracker] to expose live IMU waveforms
 * and actual sampling frequencies to Compose.
 */
class SensorsController(
    private val stream: ImuStream,
    private val clockNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() },
) {
    private val headingTracker = HeadingTracker()

    var uiState by mutableStateOf(buildState(isPaused = false))
        private set

    fun start() {
        stream.start()
        uiState = buildState(isPaused = uiState.isPaused)
    }

    fun stop() {
        stream.stop()
        uiState = uiState.copy(isListening = false)
    }

    fun refresh() {
        if (uiState.isPaused) return
        uiState = buildState(isPaused = false)
    }

    fun togglePause() {
        val nextPaused = !uiState.isPaused
        uiState = if (nextPaused) {
            uiState.copy(isPaused = true)
        } else {
            buildState(isPaused = false)
        }
    }

    fun selectSamplingRate(rate: ImuSamplingRate) {
        stream.setSamplingRate(rate)
        uiState = buildState(isPaused = false)
    }

    fun calibrateZeroHeading() {
        headingTracker.calibrateZero(stream.currentRotation())
        uiState = uiState.copy(relativeYawDeg = 0.0)
    }

    fun clearCharts() {
        stream.clearHistory()
        uiState = buildState(isPaused = uiState.isPaused)
    }

    private fun buildState(isPaused: Boolean): SensorsUiState {
        val snap = stream.snapshot(clockNanos())
        val yawRad = snap.latestFrame?.let { headingTracker.update(it) }
            ?: headingTracker.update(stream.currentRotation())
        return SensorsUiState(
            frames = snap.frames,
            rates = snap.rates,
            latestFrame = snap.latestFrame,
            relativeYawDeg = Math.toDegrees(yawRad),
            availability = snap.availability,
            samplingRate = snap.samplingRate,
            isPaused = isPaused,
            isListening = snap.isListening,
        )
    }
}
