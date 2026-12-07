"""Unit tests for generate_test_fixtures.py."""

import json
from pathlib import Path
import tempfile
import unittest

import generate_test_fixtures
import offline_bench
import user_study


class GenerateTestFixturesTest(unittest.TestCase):
    def test_generates_labeled_synthetic_fixtures_compatible_with_pipeline(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "fixtures"
            manifest = generate_test_fixtures.generate_all(out, seed=42)

            self.assertTrue(manifest["synthetic_fixture"])
            self.assertIn("SYNTHETIC", manifest["warning"])

            # Dataset sessions match recording schema and carry explicit synthetic marker
            ds_dir = out / "dataset"
            pos_meta = json.loads((ds_dir / "fixture_p01_01" / "meta.json").read_text(encoding="utf-8"))
            self.assertTrue(pos_meta["synthetic_fixture"])
            self.assertEqual(pos_meta["device"], "TEST_FIXTURE_SYNTHETIC")
            self.assertTrue((ds_dir / "fixture_p01_01" / "imu.csv").exists())
            self.assertTrue((ds_dir / "fixture_p01_01" / "hand.csv").exists())
            self.assertTrue((ds_dir / "fixture_p01_01" / "labels.csv").exists())
            self.assertTrue((ds_dir / "fixture_p01_null" / "imu.csv").exists())

            # Bench CSVs parse through offline_bench with synthetic_fixture=True
            bench_summary = offline_bench.analyze_runs([out / "bench"])
            self.assertTrue(bench_summary["synthetic_fixture"])
            self.assertEqual(bench_summary["data_source"], "SYNTHETIC_TEST_FIXTURES")
            self.assertEqual(len(bench_summary["primary_runs"]), 5)
            self.assertGreaterEqual(len(bench_summary["param_sweeps"]), 2)

            # Study blocks.json normalizes cleanly with all 48 complete blocks (12x4)
            # and analyzes cleanly on a 4-participant slice (exact n=12 permutation takes ~90s).
            study_raw = json.loads((out / "study" / "blocks.json").read_text(encoding="utf-8"))
            self.assertTrue(study_raw["synthetic_fixture"])
            self.assertIn("SYNTHETIC", study_raw["warning"])
            normalized = user_study.normalize(study_raw)
            self.assertEqual(len(normalized), 48)
            slice_report = user_study.analyze({"blocks": study_raw["blocks"][:16]})
            self.assertEqual(slice_report["blocks_used"], 16)
            self.assertEqual(slice_report["blocks_excluded"], 0)
            self.assertEqual(slice_report["by_condition"]["time_ms"]["n"], 4)

    def test_generation_is_deterministic_for_same_seed(self):
        with tempfile.TemporaryDirectory() as tmp:
            out1 = Path(tmp) / "run1"
            out2 = Path(tmp) / "run2"
            generate_test_fixtures.generate_all(out1, seed=123)
            generate_test_fixtures.generate_all(out2, seed=123)

            self.assertEqual(
                (out1 / "study" / "blocks.json").read_text(encoding="utf-8"),
                (out2 / "study" / "blocks.json").read_text(encoding="utf-8"),
            )
            self.assertEqual(
                (out1 / "bench" / "dtw_personal" / "metrics.csv").read_text(encoding="utf-8"),
                (out2 / "bench" / "dtw_personal" / "metrics.csv").read_text(encoding="utf-8"),
            )


if __name__ == "__main__":
    unittest.main()
