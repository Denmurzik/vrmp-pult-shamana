package ru.nsu.vrmp.shaman.bench

import java.nio.file.Path
import java.util.Locale

data class BenchArgs(
    val inputDir: Path,
    val recognizerId: String,
    val outPath: Path,
    val mode: EvaluationMode = EvaluationMode.STANDARD,
    val toleranceMs: Long = 500L,
    val templatesPerGesture: Int = 5,
    val params: Map<String, String> = emptyMap(),
)

/** CLI parser and runner for `:bench`. */
object BenchCli {

    const val USAGE: String =
        "Usage: bench --input <sessions-dir> --recognizer <id> --out <dir-or-csv> " +
            "[--mode standard|personal|loso] [--tolerance-ms 500] [--templates-per-gesture 5] [--param key=value]"

    fun parseArgs(args: Array<String>): BenchArgs {
        var input: String? = null
        var recognizer: String? = null
        var out: String? = null
        var mode = EvaluationMode.STANDARD
        var toleranceMs = 500L
        var templatesPerGesture = 5
        val params = linkedMapOf<String, String>()

        var i = 0
        while (i < args.size) {
            val flag = args[i]
            fun nextValue(): String {
                require(i + 1 < args.size) { "Missing value for $flag\n$USAGE" }
                return args[++i]
            }
            when (flag) {
                "--input" -> input = nextValue()
                "--recognizer" -> recognizer = nextValue()
                "--out" -> out = nextValue()
                "--mode" -> mode = EvaluationMode.parse(nextValue())
                "--tolerance-ms" -> toleranceMs = nextValue().toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid --tolerance-ms value\n$USAGE")
                "--templates-per-gesture" -> templatesPerGesture = nextValue().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid --templates-per-gesture value\n$USAGE")
                "--param" -> {
                    val raw = nextValue()
                    val eq = raw.indexOf('=')
                    require(eq > 0 && eq < raw.length - 1) {
                        "Invalid --param '$raw': expected key=value\n$USAGE"
                    }
                    val key = raw.substring(0, eq).trim()
                    val value = raw.substring(eq + 1).trim()
                    require(key.isNotEmpty() && value.isNotEmpty()) {
                        "Invalid --param '$raw': expected non-empty key=value\n$USAGE"
                    }
                    params[key] = value
                }
                else -> throw IllegalArgumentException("Unknown argument '$flag'\n$USAGE")
            }
            i++
        }

        require(!input.isNullOrBlank()) { "Missing required --input\n$USAGE" }
        require(!recognizer.isNullOrBlank()) { "Missing required --recognizer\n$USAGE" }
        require(!out.isNullOrBlank()) { "Missing required --out\n$USAGE" }

        return BenchArgs(
            inputDir = Path.of(input),
            recognizerId = recognizer.trim().lowercase(),
            outPath = Path.of(out),
            mode = mode,
            toleranceMs = toleranceMs,
            templatesPerGesture = templatesPerGesture,
            params = params.toMap(),
        )
    }

    fun run(
        args: Array<String>,
        registry: RecognizerRegistry = RecognizerRegistry.default(),
    ): EvaluationReport {
        val parsed = parseArgs(args)
        val factory = registry.factoryFor(parsed.recognizerId, parsed.params)
        val sessions = RecordingLoader.loadDataset(parsed.inputDir)
        val folds = DtwSplitPlanner.plan(
            sessions = sessions,
            mode = parsed.mode,
            personalTemplatesPerGesture = parsed.templatesPerGesture,
        )
        val evaluator = StreamingEvaluator(toleranceMs = parsed.toleranceMs)
        val report = evaluator.evaluateFolds(
            folds = folds,
            recognizerId = parsed.recognizerId,
            mode = parsed.mode,
            factory = factory,
        ).copy(params = parsed.params)
        CsvReportWriter.write(report, parsed.outPath)
        return report
    }

    fun formatSummary(report: EvaluationReport): String = String.format(
        Locale.US,
        "bench[%s/%s]: macro_f1=%.4f (P=%.4f R=%.4f) fp_per_min=%.3f latency_med=%.2fms cpu_mean=%.2fus frames=%d",
        report.recognizerId,
        report.mode.cliName,
        report.macro.f1,
        report.macro.precision,
        report.macro.recall,
        report.fpPerMinute,
        report.latency.medianMs,
        report.cpu.meanUs,
        report.cpu.totalFrames,
    )
}
