package ru.nsu.vrmp.shaman.core.game

class FogBreathDetector {
    private val windowEnergy = IntArray(WINDOW_SAMPLES)
    private var nextSample = 0
    private var windowSamples = 0
    private var sumOfSquares = 0L
    private var consecutiveLoudWindows = 0

    fun accept(samples: ShortArray, count: Int): Boolean {
        require(count in 0..samples.size)
        var detected = false
        for (index in 0 until count) {
            val sample = samples[index].toInt()
            val squared = sample * sample
            sumOfSquares += squared - windowEnergy[nextSample]
            windowEnergy[nextSample] = squared
            nextSample = (nextSample + 1) % WINDOW_SAMPLES
            if (windowSamples < WINDOW_SAMPLES) windowSamples += 1
            if (windowSamples < WINDOW_SAMPLES) continue

            if (sumOfSquares < LOUD_WINDOW_ENERGY) {
                consecutiveLoudWindows = 0
            } else if (consecutiveLoudWindows < REQUIRED_LOUD_WINDOWS) {
                consecutiveLoudWindows += 1
                if (consecutiveLoudWindows == REQUIRED_LOUD_WINDOWS) detected = true
            }
        }
        return detected
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val WINDOW_MS = 20
        private const val REQUIRED_LOUD_MS = 300
        private const val WINDOW_SAMPLES = SAMPLE_RATE_HZ * WINDOW_MS / 1_000
        // The first complete loud window already covers WINDOW_SAMPLES samples.
        private const val REQUIRED_LOUD_WINDOWS = SAMPLE_RATE_HZ * REQUIRED_LOUD_MS / 1_000 - WINDOW_SAMPLES + 1
        private const val RMS_THRESHOLD_PCM = 3277
        private const val LOUD_WINDOW_ENERGY = RMS_THRESHOLD_PCM.toLong() * RMS_THRESHOLD_PCM * WINDOW_SAMPLES
    }
}
