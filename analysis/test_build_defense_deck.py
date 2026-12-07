"""Unit tests for build_defense_deck.py."""

import json
from pathlib import Path
import tempfile
import unittest

from pptx import Presentation

import build_defense_deck
import generate_test_fixtures
import offline_bench
import user_study


def _extract_all_text(prs: Presentation) -> str:
    chunks: list[str] = []
    for slide in prs.slides:
        for shape in slide.shapes:
            if shape.has_text_frame:
                chunks.append(shape.text_frame.text)
            if shape.has_table:
                for row in shape.table.rows:
                    for cell in row.cells:
                        chunks.append(cell.text)
    return "\n".join(chunks)


class BuildDefenseDeckTest(unittest.TestCase):
    def _build_fixture_inputs(self, root: Path, *, synthetic_flag: bool = True):
        fixtures_dir = root / "fixtures"
        generate_test_fixtures.generate_all(fixtures_dir, seed=7)

        offline_summary = offline_bench.analyze_runs([fixtures_dir / "bench"])
        if not synthetic_flag:
            offline_summary["synthetic_fixture"] = False
            offline_summary["data_source"] = "REAL_BENCHMARK"

        plots_dir = root / "plots"
        offline_bench.render_plots(offline_summary, plots_dir)

        study_raw = json.loads((fixtures_dir / "study" / "blocks.json").read_text(encoding="utf-8"))
        # 4-participant slice keeps unit tests fast (<2s) while exercising full schema
        study_report = user_study.analyze({"blocks": study_raw["blocks"][:16]})
        if synthetic_flag:
            study_report["synthetic_fixture"] = True
        user_study.plot_learning(study_report["learning"]["curves"], plots_dir / "learning.png")

        offline_json = root / "offline.json"
        study_json = root / "study.json"
        offline_json.write_text(json.dumps(offline_summary, ensure_ascii=False, indent=2), encoding="utf-8")
        study_json.write_text(json.dumps(study_report, ensure_ascii=False, indent=2), encoding="utf-8")
        return offline_json, study_json, plots_dir

    def test_builds_widescreen_deck_and_renders_report_with_synthetic_auto_detection(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            offline_json, study_json, plots_dir = self._build_fixture_inputs(root, synthetic_flag=True)
            out_pptx = root / "deck.pptx"
            out_report = root / "REPORT_filled.md"

            build_defense_deck.build_deck_and_report(
                offline_json=offline_json,
                study_json=study_json,
                plots_dir=plots_dir,
                out_pptx=out_pptx,
                out_report=out_report,
                label="Данные эксперимента",  # Must be overridden because input has synthetic_fixture=True
                synthetic_demo=False,
            )

            self.assertTrue(out_pptx.exists())
            prs = Presentation(str(out_pptx))
            self.assertGreaterEqual(len(prs.slides), 10)
            self.assertLessEqual(len(prs.slides), 12)
            # Widescreen 16:9 (13.333" x 7.5")
            self.assertAlmostEqual(prs.slide_width.inches, 13.333, places=2)
            self.assertAlmostEqual(prs.slide_height.inches, 7.5, places=2)

            all_text = _extract_all_text(prs)
            self.assertIn("Пульт шамана", all_text)
            self.assertIn("СИНТЕТИЧЕСКИЕ ФИКСТУРЫ", all_text.upper())

            # Verify plots were actually embedded as picture shapes
            picture_count = sum(
                1 for slide in prs.slides for shape in slide.shapes if shape.shape_type == 13
            )
            self.assertGreaterEqual(picture_count, 5)

            # Verify rendered report has no leftover template placeholders and marks synthetic source
            report_text = out_report.read_text(encoding="utf-8")
            self.assertNotIn("{{", report_text)
            self.assertNotIn("}}", report_text)
            self.assertIn("SYNTHETIC TEST FIXTURES", report_text)
            self.assertIn("dtw (personal)", report_text)

    def test_real_label_preserved_when_inputs_are_not_synthetic(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            offline_json, study_json, plots_dir = self._build_fixture_inputs(root, synthetic_flag=False)
            out_pptx = root / "deck_real.pptx"

            build_defense_deck.build_deck_and_report(
                offline_json=offline_json,
                study_json=study_json,
                plots_dir=plots_dir,
                out_pptx=out_pptx,
                label="Данные эксперимента",
                synthetic_demo=False,
            )

            prs = Presentation(str(out_pptx))
            all_text = _extract_all_text(prs)
            self.assertIn("Данные эксперимента", all_text)
            self.assertNotIn("SYNTHETIC TEST FIXTURES", all_text)


if __name__ == "__main__":
    unittest.main()
