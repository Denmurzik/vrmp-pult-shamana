"""Unit tests for offline_bench.py."""

import json
from pathlib import Path
import tempfile
import unittest

import offline_bench


METRICS_HEADER = (
    "recognizer,mode,class,tp,fp,fn,precision,recall,f1,"
    "fp_per_min,null_duration_min,latency_median_ms,latency_p95_ms,"
    "end_to_label_median_ms,end_to_label_p95_ms,cpu_mean_us,cpu_p95_us,total_frames"
)

SPEED_HEADER = "recognizer,mode,speed,support,tp,fp,fn,precision,recall,f1"
CONFUSION_HEADER = "true_class,CATCH,BANISH,CANCEL,NONE"


def write_bench_run(
    run_dir: Path,
    *,
    recognizer: str,
    mode: str,
    class_f1: dict[str, tuple[float, float, float]],
    fp_per_min: float,
    latency_med: float,
    latency_p95: float,
    end_to_label_med: float,
    cpu_mean_us: float = 45.0,
    speed_f1: dict[str, float] | None = None,
    run_meta: dict | None = None,
) -> None:
    run_dir.mkdir(parents=True, exist_ok=True)
    rows = [METRICS_HEADER]
    for label in ("CATCH", "BANISH", "CANCEL", "MACRO"):
        prec, rec, f1 = class_f1[label]
        rows.append(
            f"{recognizer},{mode},{label},18,2,2,{prec:.6f},{rec:.6f},{f1:.6f},"
            f"{fp_per_min:.6f},5.000000,{latency_med:.6f},{latency_p95:.6f},"
            f"{end_to_label_med:.6f},{end_to_label_med + 20.0:.6f},"
            f"{cpu_mean_us:.6f},{cpu_mean_us * 1.5:.6f},12000"
        )
    (run_dir / "metrics.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")

    cm_rows = [
        CONFUSION_HEADER,
        "CATCH,18,1,0,1",
        "BANISH,1,17,0,2",
        "CANCEL,0,0,19,1",
        "NONE,1,1,0,0",
    ]
    (run_dir / "confusion_matrix.csv").write_text("\n".join(cm_rows) + "\n", encoding="utf-8")

    speeds = speed_f1 or {"slow": 0.80, "normal": 0.88, "fast": 0.82}
    sp_rows = [SPEED_HEADER]
    for sp in ("slow", "normal", "fast"):
        val = speeds[sp]
        sp_rows.append(
            f"{recognizer},{mode},{sp},20,17,2,3,{val:.6f},{val:.6f},{val:.6f}"
        )
    (run_dir / "speed_f1.csv").write_text("\n".join(sp_rows) + "\n", encoding="utf-8")

    if run_meta is not None:
        (run_dir / "run_meta.json").write_text(
            json.dumps(run_meta, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )


class OfflineBenchTest(unittest.TestCase):
    def _populate_standard_runs(self, root: Path, *, synthetic: bool = False) -> None:
        meta = {"synthetic_fixture": True} if synthetic else {"synthetic_fixture": False}
        write_bench_run(
            root / "touch_standard",
            recognizer="touch",
            mode="standard",
            class_f1={
                "CATCH": (0.99, 0.99, 0.99),
                "BANISH": (0.99, 0.98, 0.985),
                "CANCEL": (1.0, 0.99, 0.995),
                "MACRO": (0.993, 0.987, 0.99),
            },
            fp_per_min=0.0,
            latency_med=25.0,
            latency_p95=45.0,
            end_to_label_med=15.0,
            cpu_mean_us=4.0,
            speed_f1={"slow": 0.99, "normal": 0.99, "fast": 0.98},
            run_meta=meta,
        )
        write_bench_run(
            root / "threshold_standard",
            recognizer="threshold",
            mode="standard",
            class_f1={
                "CATCH": (0.92, 0.90, 0.91),
                "BANISH": (0.72, 0.68, 0.70),
                "CANCEL": (0.95, 0.93, 0.94),
                "MACRO": (0.863, 0.837, 0.85),
            },
            fp_per_min=1.6,
            latency_med=70.0,
            latency_p95=120.0,
            end_to_label_med=50.0,
            cpu_mean_us=12.0,
            speed_f1={"slow": 0.65, "normal": 0.85, "fast": 0.76},
            run_meta=meta,
        )
        write_bench_run(
            root / "dtw_personal",
            recognizer="dtw",
            mode="personal",
            class_f1={
                "CATCH": (0.90, 0.88, 0.89),
                "BANISH": (0.92, 0.90, 0.91),
                "CANCEL": (0.94, 0.92, 0.93),
                "MACRO": (0.92, 0.90, 0.91),
            },
            fp_per_min=0.9,
            latency_med=145.0,
            latency_p95=210.0,
            end_to_label_med=110.0,
            cpu_mean_us=190.0,
            speed_f1={"slow": 0.88, "normal": 0.92, "fast": 0.89},
            run_meta=meta,
        )
        write_bench_run(
            root / "dtw_loso",
            recognizer="dtw",
            mode="loso",
            class_f1={
                "CATCH": (0.85, 0.83, 0.84),
                "BANISH": (0.84, 0.82, 0.83),
                "CANCEL": (0.90, 0.88, 0.89),
                "MACRO": (0.863, 0.843, 0.853),
            },
            fp_per_min=1.2,
            latency_med=150.0,
            latency_p95=220.0,
            end_to_label_med=115.0,
            cpu_mean_us=210.0,
            speed_f1={"slow": 0.81, "normal": 0.86, "fast": 0.82},
            run_meta=meta,
        )
        write_bench_run(
            root / "camera_standard",
            recognizer="camera",
            mode="standard",
            class_f1={
                "CATCH": (0.95, 0.78, 0.857),
                "BANISH": (0.93, 0.74, 0.824),
                "CANCEL": (0.96, 0.80, 0.873),
                "MACRO": (0.947, 0.773, 0.851),
            },
            fp_per_min=0.2,
            latency_med=230.0,
            latency_p95=340.0,
            end_to_label_med=195.0,
            cpu_mean_us=320.0,
            speed_f1={"slow": 0.86, "normal": 0.87, "fast": 0.75},
            run_meta=meta,
        )
        for band, macro_f1 in [(0.10, 0.88), (0.20, 0.91), (0.35, 0.89)]:
            write_bench_run(
                root / f"sweep_dtw_band_{band:.2f}",
                recognizer="dtw",
                mode="personal",
                class_f1={
                    "CATCH": (macro_f1, macro_f1, macro_f1),
                    "BANISH": (macro_f1, macro_f1, macro_f1),
                    "CANCEL": (macro_f1, macro_f1, macro_f1),
                    "MACRO": (macro_f1, macro_f1, macro_f1),
                },
                fp_per_min=0.9,
                latency_med=140.0,
                latency_p95=205.0,
                end_to_label_med=105.0,
                run_meta={
                    **meta,
                    "sweep_group": "dtw_band_width",
                    "param_name": "band_width",
                    "param_value": band,
                },
            )

    def test_aggregates_hypotheses_and_sweeps(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._populate_standard_runs(root, synthetic=False)

            summary = offline_bench.analyze_runs([root])

            self.assertFalse(summary["synthetic_fixture"])
            self.assertEqual(summary["data_source"], "REAL_BENCHMARK")
            self.assertEqual(len(summary["primary_runs"]), 5)

            # H1: CATCH threshold vs dtw personal
            h1 = summary["hypotheses"]["h1_catch_threshold_vs_dtw"]
            self.assertAlmostEqual(h1["threshold_catch_f1"], 0.91, places=4)
            self.assertAlmostEqual(h1["dtw_catch_f1"], 0.89, places=4)
            self.assertAlmostEqual(h1["delta_f1_threshold_minus_dtw"], 0.02, places=4)
            self.assertAlmostEqual(h1["delta_latency_ms_dtw_minus_threshold"], 75.0, places=4)

            # H2: BANISH dtw vs threshold + speed stability
            h2 = summary["hypotheses"]["h2_banish_dtw_vs_threshold"]
            self.assertAlmostEqual(h2["dtw_banish_f1"], 0.91, places=4)
            self.assertAlmostEqual(h2["threshold_banish_f1"], 0.70, places=4)
            self.assertAlmostEqual(h2["delta_f1_dtw_minus_threshold"], 0.21, places=4)
            self.assertAlmostEqual(h2["dtw_speed_spread"], 0.04, places=4)
            self.assertAlmostEqual(h2["threshold_speed_spread"], 0.20, places=4)

            # H3: DTW personal vs loso
            h3 = summary["hypotheses"]["h3_dtw_personal_vs_loso"]
            self.assertAlmostEqual(h3["personal_macro_f1"], 0.91, places=4)
            self.assertAlmostEqual(h3["loso_macro_f1"], 0.853, places=4)
            self.assertAlmostEqual(h3["delta_macro_f1"], 0.057, places=4)

            # H4: camera vs IMU FP/min, recall, latency
            h4 = summary["hypotheses"]["h4_camera_vs_imu"]
            self.assertAlmostEqual(h4["camera_fp_per_min"], 0.2, places=4)
            self.assertAlmostEqual(h4["camera_macro_recall"], 0.773, places=4)
            self.assertAlmostEqual(h4["camera_latency_median_ms"], 230.0, places=4)
            self.assertLess(h4["camera_fp_per_min"], h4["threshold_fp_per_min"])

            # Parametric sweep sorted by param_value
            sweeps = summary["param_sweeps"]
            self.assertEqual(len(sweeps), 1)
            self.assertEqual(sweeps[0]["param_name"], "band_width")
            self.assertEqual(
                [p["param_value"] for p in sweeps[0]["points"]],
                [0.10, 0.20, 0.35],
            )
            # Strict JSON serialization
            encoded = json.dumps(summary, allow_nan=False)
            self.assertIn("h3_dtw_personal_vs_loso", encoded)

    def test_propagates_synthetic_fixture_flag_and_generates_all_plots(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "runs"
            plots_dir = Path(tmp) / "plots"
            self._populate_standard_runs(root, synthetic=True)

            summary = offline_bench.analyze_runs([root])
            self.assertTrue(summary["synthetic_fixture"])
            self.assertEqual(summary["data_source"], "SYNTHETIC_TEST_FIXTURES")

            generated = offline_bench.render_plots(summary, plots_dir)
            expected_names = {
                "f1_by_gesture.png",
                "f1_by_speed.png",
                "fp_and_latency.png",
                "dtw_personal_vs_loso.png",
                "param_sweep.png",
            }
            self.assertEqual({p.name for p in generated}, expected_names)
            for png in generated:
                self.assertTrue(png.exists())
                raw = png.read_bytes()
                self.assertGreater(len(raw), 1000)
                self.assertEqual(raw[:8], b"\x89PNG\r\n\x1a\n")

    def test_raises_when_no_metrics_found(self):
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError):
                offline_bench.analyze_runs([Path(tmp)])


if __name__ == "__main__":
    unittest.main()
