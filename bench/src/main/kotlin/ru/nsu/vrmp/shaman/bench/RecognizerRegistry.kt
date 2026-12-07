package ru.nsu.vrmp.shaman.bench

import ru.nsu.vrmp.shaman.core.input.ImuFrame
import ru.nsu.vrmp.shaman.core.recognition.CameraRecognizer
import ru.nsu.vrmp.shaman.core.recognition.DtwRecognizer
import ru.nsu.vrmp.shaman.core.recognition.DtwTemplate
import ru.nsu.vrmp.shaman.core.recognition.FeatureSet
import ru.nsu.vrmp.shaman.core.recognition.GestureRecognizer
import ru.nsu.vrmp.shaman.core.recognition.ThresholdRecognizer
import ru.nsu.vrmp.shaman.core.recognition.TouchRecognizer

/** Creates a fresh [GestureRecognizer], optionally initialized with DTW templates. */
fun interface RecognizerFactory {
    fun create(templates: List<TemplateSegment>): GestureRecognizer
}

/**
 * Resolves CLI `--param key=value` overrides into a bound [RecognizerFactory],
 * failing fast if any key is unknown or any value is invalid.
 */
fun interface ParameterizedRecognizerFactory {
    fun bind(params: Map<String, String>): RecognizerFactory
}

/** Registry mapping CLI recognizer IDs to [ParameterizedRecognizerFactory] instances. */
class RecognizerRegistry {
    private val factories = linkedMapOf<String, ParameterizedRecognizerFactory>()

    fun register(id: String, factory: RecognizerFactory) {
        register(id, ParameterizedRecognizerFactory { params ->
            require(params.isEmpty()) {
                "Recognizer '${id.trim().lowercase()}' does not accept parameters: ${params.keys.sorted().joinToString()}"
            }
            factory
        })
    }

    fun register(id: String, factory: ParameterizedRecognizerFactory) {
        val normalized = id.trim().lowercase()
        require(normalized.isNotEmpty()) { "Recognizer id must not be blank" }
        factories[normalized] = factory
    }

    fun factoryFor(id: String, params: Map<String, String> = emptyMap()): RecognizerFactory {
        val normalized = id.trim().lowercase()
        val parameterized = factories[normalized]
            ?: throw IllegalArgumentException(
                "Unknown recognizer '$id'. Available: ${availableIds().sorted().joinToString()}",
            )
        return parameterized.bind(params)
    }

    fun create(
        id: String,
        templates: List<TemplateSegment> = emptyList(),
        params: Map<String, String> = emptyMap(),
    ): GestureRecognizer = factoryFor(id, params).create(templates)

    fun availableIds(): Set<String> = factories.keys.toSet()

    companion object {
        private const val NANOS_PER_MS = 1_000_000L

        fun default(): RecognizerRegistry = RecognizerRegistry().apply {
            register("touch", RecognizerFactory { TouchRecognizer() })
            register("threshold", ParameterizedRecognizerFactory { params ->
                val config = buildThresholdConfig(params)
                RecognizerFactory { ThresholdRecognizer(config) }
            })
            register("dtw", ParameterizedRecognizerFactory { params ->
                val config = buildDtwConfig(params)
                RecognizerFactory { templates ->
                    DtwRecognizer(templates = convertTemplates(templates), config = config)
                }
            })
            register("camera", ParameterizedRecognizerFactory { params ->
                val config = buildCameraConfig(params)
                RecognizerFactory { CameraRecognizer(config) }
            })
        }

        internal fun convertTemplates(templates: List<TemplateSegment>): List<DtwTemplate> =
            templates.mapNotNull { segment ->
                val imuFrames = segment.frames.filterIsInstance<ImuFrame>()
                if (imuFrames.isEmpty()) null else DtwTemplate(gesture = segment.label.gesture, samples = imuFrames)
            }

        internal fun buildThresholdConfig(params: Map<String, String>): ThresholdRecognizer.Config {
            val defaults = ThresholdRecognizer.Config()
            var emaAlpha = defaults.emaAlpha
            var catchStartThreshold = defaults.catchStartThreshold
            var catchEndThreshold = defaults.catchEndThreshold
            var catchMinDurationMs = defaults.catchMinDurationMs
            var catchMaxDurationMs = defaults.catchMaxDurationMs
            var catchPeakForFullConfidence = defaults.catchPeakForFullConfidence
            var shakeThreshold = defaults.shakeThreshold
            var shakeReleaseThreshold = defaults.shakeReleaseThreshold
            var shakeWindowMs = defaults.shakeWindowMs
            var shakeMinSignChanges = defaults.shakeMinSignChanges
            var shakeCandidateSignChanges = defaults.shakeCandidateSignChanges
            var shakeCooldownMs = defaults.shakeCooldownMs
            var banishAngularRateStart = defaults.banishAngularRateStart
            var banishAngularRateStop = defaults.banishAngularRateStop
            var banishCandidateAngleRad = defaults.banishCandidateAngleRad
            var banishTargetAngleRad = defaults.banishTargetAngleRad
            var banishMinDurationMs = defaults.banishMinDurationMs
            var banishMaxDurationMs = defaults.banishMaxDurationMs
            var banishPauseTimeoutMs = defaults.banishPauseTimeoutMs

            for ((key, raw) in params) {
                when (key) {
                    "emaAlpha" -> emaAlpha = parseDouble(key, raw)
                    "catchStartThreshold", "flickStart" -> catchStartThreshold = parseDouble(key, raw)
                    "catchEndThreshold", "flickEnd" -> catchEndThreshold = parseDouble(key, raw)
                    "catchMinDurationMs", "flickMinDurationMs" -> catchMinDurationMs = parseLong(key, raw)
                    "catchMaxDurationMs", "flickMaxDurationMs" -> catchMaxDurationMs = parseLong(key, raw)
                    "catchPeakForFullConfidence" -> catchPeakForFullConfidence = parseDouble(key, raw)
                    "shakeThreshold" -> shakeThreshold = parseDouble(key, raw)
                    "shakeReleaseThreshold" -> shakeReleaseThreshold = parseDouble(key, raw)
                    "shakeWindowMs" -> shakeWindowMs = parseLong(key, raw)
                    "shakeMinSignChanges" -> shakeMinSignChanges = parseInt(key, raw)
                    "shakeCandidateSignChanges" -> shakeCandidateSignChanges = parseInt(key, raw)
                    "shakeCooldownMs" -> shakeCooldownMs = parseLong(key, raw)
                    "banishAngularRateStart" -> banishAngularRateStart = parseDouble(key, raw)
                    "banishAngularRateStop" -> banishAngularRateStop = parseDouble(key, raw)
                    "banishCandidateAngleRad" -> banishCandidateAngleRad = parseDouble(key, raw)
                    "banishTargetAngleRad" -> banishTargetAngleRad = parseDouble(key, raw)
                    "circleAngleDeg" -> banishTargetAngleRad = Math.toRadians(parseDouble(key, raw))
                    "banishMinDurationMs" -> banishMinDurationMs = parseLong(key, raw)
                    "banishMaxDurationMs" -> banishMaxDurationMs = parseLong(key, raw)
                    "banishPauseTimeoutMs" -> banishPauseTimeoutMs = parseLong(key, raw)
                    else -> throw IllegalArgumentException(
                        "Unknown parameter '$key' for recognizer 'threshold'.",
                    )
                }
            }
            return ThresholdRecognizer.Config(
                emaAlpha = emaAlpha,
                catchStartThreshold = catchStartThreshold,
                catchEndThreshold = catchEndThreshold,
                catchMinDurationMs = catchMinDurationMs,
                catchMaxDurationMs = catchMaxDurationMs,
                catchPeakForFullConfidence = catchPeakForFullConfidence,
                shakeThreshold = shakeThreshold,
                shakeReleaseThreshold = shakeReleaseThreshold,
                shakeWindowMs = shakeWindowMs,
                shakeMinSignChanges = shakeMinSignChanges,
                shakeCandidateSignChanges = shakeCandidateSignChanges,
                shakeCooldownMs = shakeCooldownMs,
                banishAngularRateStart = banishAngularRateStart,
                banishAngularRateStop = banishAngularRateStop,
                banishCandidateAngleRad = banishCandidateAngleRad,
                banishTargetAngleRad = banishTargetAngleRad,
                banishMinDurationMs = banishMinDurationMs,
                banishMaxDurationMs = banishMaxDurationMs,
                banishPauseTimeoutMs = banishPauseTimeoutMs,
            )
        }

        internal fun buildDtwConfig(params: Map<String, String>): DtwRecognizer.Config {
            val defaults = DtwRecognizer.Config()
            var sakoeChibaBandRatio = defaults.sakoeChibaBandRatio
            var featureSet = defaults.featureSet
            var rejectThreshold = defaults.rejectThreshold
            var energyStartThreshold = defaults.energyStartThreshold
            var energyEndThreshold = defaults.energyEndThreshold
            var gyroEnergyWeight = defaults.gyroEnergyWeight
            var minDurationNanos = defaults.minDurationNanos
            var maxDurationNanos = defaults.maxDurationNanos
            var endHoldNanos = defaults.endHoldNanos
            var resampleLength = defaults.resampleLength
            var emaAlpha = defaults.emaAlpha

            for ((key, raw) in params) {
                when (key) {
                    "sakoeChibaBandRatio", "bandRatio" -> sakoeChibaBandRatio = parseDouble(key, raw)
                    "featureSet" -> featureSet = parseFeatureSet(key, raw)
                    "rejectThreshold" -> rejectThreshold = parseDouble(key, raw)
                    "energyStartThreshold" -> energyStartThreshold = parseDouble(key, raw)
                    "energyEndThreshold" -> energyEndThreshold = parseDouble(key, raw)
                    "gyroEnergyWeight" -> gyroEnergyWeight = parseDouble(key, raw)
                    "minDurationNanos" -> minDurationNanos = parseLong(key, raw)
                    "minDurationMs" -> minDurationNanos = parseLong(key, raw) * NANOS_PER_MS
                    "maxDurationNanos" -> maxDurationNanos = parseLong(key, raw)
                    "maxDurationMs" -> maxDurationNanos = parseLong(key, raw) * NANOS_PER_MS
                    "endHoldNanos" -> endHoldNanos = parseLong(key, raw)
                    "endHoldMs" -> endHoldNanos = parseLong(key, raw) * NANOS_PER_MS
                    "resampleLength" -> resampleLength = parseInt(key, raw)
                    "emaAlpha" -> emaAlpha = parseDouble(key, raw)
                    else -> throw IllegalArgumentException(
                        "Unknown parameter '$key' for recognizer 'dtw'.",
                    )
                }
            }
            return DtwRecognizer.Config(
                sakoeChibaBandRatio = sakoeChibaBandRatio,
                featureSet = featureSet,
                rejectThreshold = rejectThreshold,
                energyStartThreshold = energyStartThreshold,
                energyEndThreshold = energyEndThreshold,
                gyroEnergyWeight = gyroEnergyWeight,
                minDurationNanos = minDurationNanos,
                maxDurationNanos = maxDurationNanos,
                endHoldNanos = endHoldNanos,
                resampleLength = resampleLength,
                emaAlpha = emaAlpha,
            )
        }

        internal fun buildCameraConfig(params: Map<String, String>): CameraRecognizer.Config {
            val defaults = CameraRecognizer.Config()
            var openHandCurl = defaults.openHandCurl
            var fistCandidateCurl = defaults.fistCandidateCurl
            var closedHandCurl = defaults.closedHandCurl
            var fistWindowNanos = defaults.fistWindowNanos
            var handLossNanos = defaults.handLossNanos
            var waveWindowNanos = defaults.waveWindowNanos
            var circleWindowNanos = defaults.circleWindowNanos
            var minCircleAngle = defaults.minCircleAngle

            for ((key, raw) in params) {
                when (key) {
                    "openHandCurl" -> openHandCurl = parseDouble(key, raw)
                    "fistCandidateCurl" -> fistCandidateCurl = parseDouble(key, raw)
                    "closedHandCurl" -> closedHandCurl = parseDouble(key, raw)
                    "fistWindowNanos" -> fistWindowNanos = parseLong(key, raw)
                    "fistWindowMs" -> fistWindowNanos = parseLong(key, raw) * NANOS_PER_MS
                    "handLossNanos" -> handLossNanos = parseLong(key, raw)
                    "handLossMs" -> handLossNanos = parseLong(key, raw) * NANOS_PER_MS
                    "waveWindowNanos" -> waveWindowNanos = parseLong(key, raw)
                    "waveWindowMs" -> waveWindowNanos = parseLong(key, raw) * NANOS_PER_MS
                    "circleWindowNanos" -> circleWindowNanos = parseLong(key, raw)
                    "circleWindowMs" -> circleWindowNanos = parseLong(key, raw) * NANOS_PER_MS
                    "minCircleAngle" -> minCircleAngle = parseDouble(key, raw)
                    "minCircleAngleDeg" -> minCircleAngle = Math.toRadians(parseDouble(key, raw))
                    else -> throw IllegalArgumentException(
                        "Unknown parameter '$key' for recognizer 'camera'.",
                    )
                }
            }
            return CameraRecognizer.Config(
                openHandCurl = openHandCurl,
                fistCandidateCurl = fistCandidateCurl,
                closedHandCurl = closedHandCurl,
                fistWindowNanos = fistWindowNanos,
                handLossNanos = handLossNanos,
                waveWindowNanos = waveWindowNanos,
                circleWindowNanos = circleWindowNanos,
                minCircleAngle = minCircleAngle,
            )
        }

        private fun parseDouble(key: String, raw: String): Double =
            raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                ?: throw IllegalArgumentException("Invalid value '$raw' for parameter '$key': expected finite number")

        private fun parseLong(key: String, raw: String): Long =
            raw.toLongOrNull()
                ?: throw IllegalArgumentException("Invalid value '$raw' for parameter '$key': expected integer")

        private fun parseInt(key: String, raw: String): Int =
            raw.toIntOrNull()
                ?: throw IllegalArgumentException("Invalid value '$raw' for parameter '$key': expected integer")

        private fun parseFeatureSet(key: String, raw: String): FeatureSet =
            FeatureSet.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException(
                    "Invalid value '$raw' for parameter '$key': expected one of ${FeatureSet.entries.joinToString()}",
                )
    }
}
