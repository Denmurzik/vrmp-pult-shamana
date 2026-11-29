package ru.nsu.vrmp.shaman.sensors

import ru.nsu.vrmp.shaman.core.input.ImuFrame

/**
 * Bounded time-window ring buffer storing recent [ImuFrame] samples for live plotting.
 */
class ImuSignalBuffer(
    private val windowNanos: Long = DEFAULT_WINDOW_NANOS,
    private val maxSamples: Int = DEFAULT_MAX_SAMPLES,
) {
    init {
        require(windowNanos > 0L) { "windowNanos must be > 0, got $windowNanos" }
        require(maxSamples > 0) { "maxSamples must be > 0, got $maxSamples" }
    }

    private val frames = ArrayDeque<ImuFrame>()

    fun append(frame: ImuFrame) {
        val last = frames.lastOrNull()
        if (last != null && frame.tNanos < last.tNanos) {
            frames.clear()
        }
        frames.addLast(frame)
        val cutoff = frame.tNanos - windowNanos
        while (frames.size > maxSamples || (frames.isNotEmpty() && frames.first().tNanos < cutoff)) {
            frames.removeFirst()
        }
    }

    fun snapshot(): List<ImuFrame> = frames.toList()

    fun clear() {
        frames.clear()
    }

    companion object {
        const val DEFAULT_WINDOW_NANOS: Long = 4_000_000_000L
        const val DEFAULT_MAX_SAMPLES: Int = 1200
    }
}
