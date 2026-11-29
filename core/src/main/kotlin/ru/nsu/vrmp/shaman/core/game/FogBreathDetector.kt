package ru.nsu.vrmp.shaman.core.game

class FogBreathDetector {
    private var windowSamples = 0
    private var sumOfSquares = 0L
    private var loudWindows = 0

    fun accept(samples: ShortArray, count: Int): Boolean {
        require(count in 0..samples.size)
        var detected = false
        for (index in 0 until count) {
            val sample = samples[index].toInt()
            sumOfSquares += sample * sample
            windowSamples += 1
            if (windowSamples == WINDOW_SAMPLES) {
                if (sumOfSquares < LOUD_WINDOW_ENERGY) {
                    loudWindows = 0
                } else if (loudWindows < REQUIRED_LOUD_WINDOWS) {
                    loudWindows += 1
                    if (loudWindows == REQUIRED_LOUD_WINDOWS) detected = true
                }
                windowSamples = 0
                sumOfSquares = 0L
            }
        }
        return detected
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val WINDOW_MS = 20
        private const val WINDOW_SAMPLES = SAMPLE_RATE_HZ * WINDOW_MS / 1_000
        private const val REQUIRED_LOUD_WINDOWS = 300 / WINDOW_MS
        private const val RMS_THRESHOLD_PCM = 3277
        private const val LOUD_WINDOW_ENERGY = RMS_THRESHOLD_PCM.toLong() * RMS_THRESHOLD_PCM * WINDOW_SAMPLES
    }
}
