package ru.nsu.vrmp.shaman.bench

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BenchCliTest {

    @Test
    fun `parses cli arguments and rejects unknown recognizer`(@TempDir tempDir: Path) {
        val parsed = BenchCli.parseArgs(
            arrayOf(
                "--input", tempDir.toString(),
                "--recognizer", "touch",
                "--out", tempDir.resolve("out").toString(),
                "--mode", "loso",
                "--tolerance-ms", "750",
            ),
        )
        assertEquals(tempDir, parsed.inputDir)
        assertEquals("touch", parsed.recognizerId)
        assertEquals(EvaluationMode.LOSO, parsed.mode)
        assertEquals(750L, parsed.toleranceMs)

        val registry = RecognizerRegistry.default()
        assertTrue("touch" in registry.availableIds())
        assertThrows(IllegalArgumentException::class.java) {
            registry.create("nonexistent")
        }
    }

    @Test
    fun `runs end to end and writes valid Locale US csv reports`(@TempDir tempDir: Path) {
        val sessionDir = tempDir.resolve("sessions/s01")
        Files.createDirectories(sessionDir)
        Files.writeString(sessionDir.resolve("meta.json"), """{"session_id":"s01","participant_id":"P01","condition":"dataset"}""")
        Files.writeString(
            sessionDir.resolve("imu.csv"),
            """
            t_ns,ax,ay,az,gx,gy,gz,qw,qx,qy,qz
            1000000000,0.0,0.0,0.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0
            2000000000,0.0,1.0,0.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0
            """.trimIndent(),
        )
        Files.writeString(
            sessionDir.resolve("labels.csv"),
            """
            t_start_ns,t_end_ns,gesture,speed
            1000000000,1500000000,CATCH,normal
            """.trimIndent(),
        )

        val outDir = tempDir.resolve("out")
        val report = BenchCli.run(
            arrayOf(
                "--input", tempDir.resolve("sessions").toString(),
                "--recognizer", "touch",
                "--out", outDir.toString(),
                "--mode", "standard",
                "--tolerance-ms", "500",
            ),
        )

        assertEquals("touch", report.recognizerId)
        assertEquals(2L, report.cpu.totalFrames)

        val metricsCsv = outDir.resolve("metrics.csv")
        val cmCsv = outDir.resolve("confusion_matrix.csv")
        val speedCsv = outDir.resolve("speed_f1.csv")

        assertTrue(Files.exists(metricsCsv))
        assertTrue(Files.exists(cmCsv))
        assertTrue(Files.exists(speedCsv))

        val metricsLines = Files.readAllLines(metricsCsv)
        assertEquals(5, metricsLines.size) // header + CATCH, BANISH, CANCEL, MACRO
        assertTrue(metricsLines[0].startsWith("recognizer,mode,class,tp,fp,fn,precision,recall,f1"))
        assertTrue(metricsLines.any { it.startsWith("touch,standard,MACRO,") })
        // Locale.US dot decimal check (no stray comma-decimals breaking column count)
        val expectedCols = metricsLines[0].split(',').size
        assertTrue(metricsLines.drop(1).all { it.split(',').size == expectedCols })

        val cmLines = Files.readAllLines(cmCsv)
        assertEquals(5, cmLines.size) // header + CATCH, BANISH, CANCEL, NONE
        assertEquals("true_class,CATCH,BANISH,CANCEL,NONE", cmLines[0])

        val speedLines = Files.readAllLines(speedCsv)
        assertEquals(4, speedLines.size) // header + SLOW, NORMAL, FAST
        assertTrue(speedLines[0].startsWith("recognizer,mode,speed,support,tp,fp,fn,precision,recall,f1"))
    }

    @Test
    fun `parses repeated param flags and rejects malformed param`(@TempDir tempDir: Path) {
        val parsed = BenchCli.parseArgs(
            arrayOf(
                "--input", tempDir.toString(),
                "--recognizer", "dtw",
                "--out", tempDir.resolve("out").toString(),
                "--param", "bandRatio=0.2",
                "--param", "rejectThreshold=1.5",
                "--param", "featureSet=LIN_ACC_AND_GYRO",
            ),
        )
        assertEquals(
            mapOf(
                "bandRatio" to "0.2",
                "rejectThreshold" to "1.5",
                "featureSet" to "LIN_ACC_AND_GYRO",
            ),
            parsed.params,
        )

        assertThrows(IllegalArgumentException::class.java) {
            BenchCli.parseArgs(
                arrayOf(
                    "--input", tempDir.toString(),
                    "--recognizer", "dtw",
                    "--out", tempDir.resolve("out").toString(),
                    "--param", "missingEquals",
                ),
            )
        }
    }

    @Test
    fun `runs end to end with threshold dtw personal loso and camera writing run_meta json`(@TempDir tempDir: Path) {
        val sessionsDir = tempDir.resolve("sessions")
        writeSyntheticImuSession(sessionsDir.resolve("p01_s01"), "p01_s01", "P01", flickCount = 2)
        writeSyntheticImuSession(sessionsDir.resolve("p02_s01"), "p02_s01", "P02", flickCount = 2)
        writeSyntheticHandSession(sessionsDir.resolve("p01_cam"), "p01_cam", "P01")

        // 1. Threshold with --param overrides
        val thresholdOut = tempDir.resolve("out_threshold")
        val thresholdReport = BenchCli.run(
            arrayOf(
                "--input", sessionsDir.toString(),
                "--recognizer", "threshold",
                "--out", thresholdOut.toString(),
                "--param", "flickStart=5.0",
                "--param", "circleAngleDeg=300",
            ),
        )
        assertEquals("threshold", thresholdReport.recognizerId)
        assertTrue(thresholdReport.perClass.getValue(ru.nsu.vrmp.shaman.core.recognition.Gesture.CATCH).tp >= 1)
        assertTrue(Files.exists(thresholdOut.resolve("run_meta.json")))
        val thresholdMeta = Files.readString(thresholdOut.resolve("run_meta.json"))
        assertTrue(thresholdMeta.contains("\"flickStart\": \"5.0\"") || thresholdMeta.contains("\"flickStart\":\"5.0\""))

        // 2. DTW in PERSONAL mode with --templates-per-gesture 1 and --param overrides
        val dtwPersonalOut = tempDir.resolve("out_dtw_personal")
        val dtwPersonalReport = BenchCli.run(
            arrayOf(
                "--input", sessionsDir.toString(),
                "--recognizer", "dtw",
                "--mode", "personal",
                "--templates-per-gesture", "1",
                "--out", dtwPersonalOut.toString(),
                "--param", "bandRatio=0.2",
                "--param", "rejectThreshold=1.5",
            ),
        )
        assertEquals("dtw", dtwPersonalReport.recognizerId)
        assertTrue(dtwPersonalReport.perClass.getValue(ru.nsu.vrmp.shaman.core.recognition.Gesture.CATCH).tp >= 1)
        assertTrue(Files.exists(dtwPersonalOut.resolve("run_meta.json")))

        // 3. DTW in LOSO mode
        val dtwLosoOut = tempDir.resolve("out_dtw_loso")
        val dtwLosoReport = BenchCli.run(
            arrayOf(
                "--input", sessionsDir.toString(),
                "--recognizer", "dtw",
                "--mode", "loso",
                "--out", dtwLosoOut.toString(),
            ),
        )
        assertEquals("dtw", dtwLosoReport.recognizerId)
        assertTrue(dtwLosoReport.perClass.getValue(ru.nsu.vrmp.shaman.core.recognition.Gesture.CATCH).tp >= 1)

        // 4. Camera with --param overrides
        val camOut = tempDir.resolve("out_camera")
        val camReport = BenchCli.run(
            arrayOf(
                "--input", sessionsDir.toString(),
                "--recognizer", "camera",
                "--out", camOut.toString(),
                "--param", "closedHandCurl=0.45",
                "--param", "circleWindowMs=1500",
            ),
        )
        assertEquals("camera", camReport.recognizerId)
        assertTrue(Files.exists(camOut.resolve("metrics.csv")))
        assertTrue(Files.exists(camOut.resolve("run_meta.json")))
    }

    private fun writeSyntheticImuSession(dir: Path, sessionId: String, participantId: String, flickCount: Int) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("meta.json"), """{"session_id":"$sessionId","participant_id":"$participantId","condition":"dataset"}""")
        val imuRows = mutableListOf("t_ns,ax,ay,az,gx,gy,gz,qw,qx,qy,qz")
        val labelRows = mutableListOf("t_start_ns,t_end_ns,gesture,speed")
        val stepNs = 20_000_000L // 50 Hz
        for (rep in 0 until flickCount) {
            val baseNs = (rep + 1) * 2_000_000_000L
            for (i in 0 until 27) {
                val ay = if (i in 2..10) 10.0 else 0.0
                imuRows += "${baseNs + i * stepNs},0.0,$ay,0.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0"
            }
            labelRows += "${baseNs + 2 * stepNs},${baseNs + 10 * stepNs},CATCH,normal"
        }
        Files.writeString(dir.resolve("imu.csv"), imuRows.joinToString("\n"))
        Files.writeString(dir.resolve("labels.csv"), labelRows.joinToString("\n"))
    }

    private fun writeSyntheticHandSession(dir: Path, sessionId: String, participantId: String) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("meta.json"), """{"session_id":"$sessionId","participant_id":"$participantId","condition":"dataset"}""")
        val header = buildString {
            append("t_ns,present")
            for (i in 0 until 21) append(",x$i,y$i,z$i")
        }
        val openCoords = buildHandRow(1_000_000_000L, flex = 0.0)
        val midCoords = buildHandRow(1_020_000_000L, flex = 0.5)
        val closedCoords = buildHandRow(1_040_000_000L, flex = 1.0)
        Files.writeString(dir.resolve("hand.csv"), listOf(header, openCoords, midCoords, closedCoords).joinToString("\n"))
        Files.writeString(
            dir.resolve("labels.csv"),
            "t_start_ns,t_end_ns,gesture,speed\n1020000000,1040000000,CATCH,normal\n",
        )
    }

    private fun buildHandRow(tNs: Long, flex: Double): String {
        val pts = MutableList(21) { Triple(0.5, 0.7, 0.0) }
        for ((finger, mcp) in listOf(5, 9, 13, 17).withIndex()) {
            val x = 0.44 + 0.04 * finger
            pts[mcp] = Triple(x, 0.55, 0.0)
            pts[mcp + 1] = Triple(x, 0.50, 0.0)
            pts[mcp + 2] = Triple(x, 0.46 + flex * 0.06, -flex * 0.04)
            pts[mcp + 3] = Triple(x, 0.42 + flex * 0.13, -flex * 0.025)
        }
        return buildString {
            append("$tNs,true")
            for ((x, y, z) in pts) append(",$x,$y,$z")
        }
    }
}
