package ru.nsu.vrmp.shaman.settings

import android.content.Context
import ru.nsu.vrmp.shaman.core.calibration.CalibrationProfile
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.core.recognition.CameraRecognizer
import ru.nsu.vrmp.shaman.core.recognition.DtwRecognizer
import ru.nsu.vrmp.shaman.core.recognition.DtwTemplate
import ru.nsu.vrmp.shaman.core.recognition.GestureRecognizer
import ru.nsu.vrmp.shaman.core.recognition.ThresholdRecognizer
import ru.nsu.vrmp.shaman.core.recognition.TouchRecognizer
import java.io.File
import java.util.Locale
import java.util.Properties

/**
 * User-configurable input mode and recognizer parameters persisted in app-private storage.
 */
data class AppSettings(
    val inputMode: InputCondition = InputCondition.TOUCH,
    val flickStartThreshold: Double = ThresholdRecognizer.Config().catchStartThreshold,
    val banishAngleDeg: Double = DEFAULT_BANISH_ANGLE_DEG,
    val dtwRejectThreshold: Double = DtwRecognizer.Config().rejectThreshold,
    val debugOverlayEnabled: Boolean = false,
) {
    companion object {
        const val DEFAULT_BANISH_ANGLE_DEG = 300.0
        const val MIN_FLICK_THRESHOLD = 3.0
        const val MAX_FLICK_THRESHOLD = 18.0
        const val MIN_BANISH_ANGLE_DEG = 180.0
        const val MAX_BANISH_ANGLE_DEG = 360.0
        const val MIN_DTW_THRESHOLD = 0.2
        const val MAX_DTW_THRESHOLD = 3.0
    }
}

interface SettingsStore {
    fun load(): AppSettings
    fun save(settings: AppSettings)
}

class InMemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private var current = initial
    override fun load(): AppSettings = current
    override fun save(settings: AppSettings) {
        current = settings
    }
}

/** Persists [AppSettings] in `filesDir/app_settings.properties`. */
class FileSettingsStore(private val file: File) : SettingsStore {

    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    override fun load(): AppSettings {
        if (!file.isFile) return AppSettings()
        return runCatching {
            val props = Properties()
            file.inputStream().use { props.load(it) }
            val defaults = AppSettings()
            val mode = props.getProperty(KEY_INPUT_MODE)
                ?.let { raw -> InputCondition.entries.firstOrNull { it.name == raw } }
                ?: defaults.inputMode
            val flick = props.getProperty(KEY_FLICK_THRESHOLD)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(AppSettings.MIN_FLICK_THRESHOLD, AppSettings.MAX_FLICK_THRESHOLD)
                ?: defaults.flickStartThreshold
            val banish = props.getProperty(KEY_BANISH_ANGLE_DEG)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(AppSettings.MIN_BANISH_ANGLE_DEG, AppSettings.MAX_BANISH_ANGLE_DEG)
                ?: defaults.banishAngleDeg
            val dtw = props.getProperty(KEY_DTW_REJECT_THRESHOLD)?.toDoubleOrNull()
                ?.takeIf { it.isFinite() }
                ?.coerceIn(AppSettings.MIN_DTW_THRESHOLD, AppSettings.MAX_DTW_THRESHOLD)
                ?: defaults.dtwRejectThreshold
            val debug = props.getProperty(KEY_DEBUG_OVERLAY)?.toBooleanStrictOrNull()
                ?: defaults.debugOverlayEnabled
            AppSettings(
                inputMode = mode,
                flickStartThreshold = flick,
                banishAngleDeg = banish,
                dtwRejectThreshold = dtw,
                debugOverlayEnabled = debug,
            )
        }.getOrDefault(AppSettings())
    }

    override fun save(settings: AppSettings) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            setProperty(KEY_INPUT_MODE, settings.inputMode.name)
            setProperty(KEY_FLICK_THRESHOLD, String.format(Locale.US, "%.4f", settings.flickStartThreshold))
            setProperty(KEY_BANISH_ANGLE_DEG, String.format(Locale.US, "%.2f", settings.banishAngleDeg))
            setProperty(KEY_DTW_REJECT_THRESHOLD, String.format(Locale.US, "%.4f", settings.dtwRejectThreshold))
            setProperty(KEY_DEBUG_OVERLAY, settings.debugOverlayEnabled.toString())
        }
        file.outputStream().use { props.store(it, "Shaman Remote App Settings") }
    }

    companion object {
        const val FILE_NAME = "app_settings.properties"
        private const val KEY_INPUT_MODE = "input_mode"
        private const val KEY_FLICK_THRESHOLD = "flick_start_threshold"
        private const val KEY_BANISH_ANGLE_DEG = "banish_angle_deg"
        private const val KEY_DTW_REJECT_THRESHOLD = "dtw_reject_threshold"
        private const val KEY_DEBUG_OVERLAY = "debug_overlay_enabled"
    }
}

/** Builds the active [GestureRecognizer] for the requested [InputCondition] and [AppSettings]. */
fun createRecognizer(
    mode: InputCondition,
    settings: AppSettings = AppSettings(),
    calibrationProfile: CalibrationProfile? = null,
): GestureRecognizer = when (mode) {
    InputCondition.TOUCH -> TouchRecognizer()

    InputCondition.THRESHOLD -> {
        val base = ThresholdRecognizer.Config()
        val start = settings.flickStartThreshold.coerceIn(
            AppSettings.MIN_FLICK_THRESHOLD,
            AppSettings.MAX_FLICK_THRESHOLD,
        )
        val end = minOf(base.catchEndThreshold, start * 0.5)
        val peak = maxOf(base.catchPeakForFullConfidence, start + 2.0)
        val banishRad = Math.toRadians(
            settings.banishAngleDeg.coerceIn(
                AppSettings.MIN_BANISH_ANGLE_DEG,
                AppSettings.MAX_BANISH_ANGLE_DEG,
            ),
        )
        val banishCandidateRad = minOf(base.banishCandidateAngleRad, banishRad * 0.5)
        ThresholdRecognizer(
            base.copy(
                catchStartThreshold = start,
                catchEndThreshold = end,
                catchPeakForFullConfidence = peak,
                banishCandidateAngleRad = banishCandidateRad,
                banishTargetAngleRad = banishRad,
            ),
        )
    }

    InputCondition.DTW -> {
        val templates = calibrationProfile?.let { DtwTemplate.fromCalibration(it) }.orEmpty()
        val rejectThreshold = settings.dtwRejectThreshold.coerceIn(
            AppSettings.MIN_DTW_THRESHOLD,
            AppSettings.MAX_DTW_THRESHOLD,
        )
        DtwRecognizer(
            templates = templates,
            config = DtwRecognizer.Config(rejectThreshold = rejectThreshold),
        )
    }

    InputCondition.CAMERA -> CameraRecognizer()
}

fun recognizerParamsMap(
    mode: InputCondition,
    settings: AppSettings,
    calibrationProfile: CalibrationProfile?,
): Map<String, String> = when (mode) {
    InputCondition.TOUCH -> mapOf("recognizer" to "touch")
    InputCondition.THRESHOLD -> mapOf(
        "recognizer" to "threshold",
        "flick_start_threshold" to String.format(Locale.US, "%.2f", settings.flickStartThreshold),
        "banish_angle_deg" to String.format(Locale.US, "%.0f", settings.banishAngleDeg),
    )
    InputCondition.DTW -> mapOf(
        "recognizer" to "dtw",
        "dtw_reject_threshold" to String.format(Locale.US, "%.2f", settings.dtwRejectThreshold),
        "templates" to (calibrationProfile?.let { DtwTemplate.fromCalibration(it).size } ?: 0).toString(),
    )
    InputCondition.CAMERA -> mapOf("recognizer" to "camera")
}

fun inputModeLabel(mode: InputCondition): String = when (mode) {
    InputCondition.TOUCH -> "Тач"
    InputCondition.THRESHOLD -> "Пороги"
    InputCondition.DTW -> "DTW"
    InputCondition.CAMERA -> "Камера"
}

fun inputModeChipLabel(mode: InputCondition): String = when (mode) {
    InputCondition.TOUCH -> "тач"
    InputCondition.THRESHOLD -> "пороги"
    InputCondition.DTW -> "DTW"
    InputCondition.CAMERA -> "камера"
}
