import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from import_study_export import import_exports


class ImportStudyExportTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def archive(self, name, event_type, **payload):
        path = self.root / name
        event = {
            "t_ns": 10,
            "source": "experiment",
            "type": event_type,
            "payload": {"participant_id": "P01", "position": 1, "condition": "touch", **payload},
        }
        with ZipFile(path, "w") as archive:
            archive.writestr("data/experiment/P01_b1_touch_1/events.jsonl", json.dumps(event) + "\n")
        return path

    def test_completed_block_imports_final_counters(self):
        path = self.archive(
            "complete.zip", "block_ended", score=3, errors=2, misses=4, cancelled=1, rounds_completed=3,
        )
        self.assertEqual({"blocks": [{
            "participant_id": "P01", "position": 1, "condition": "touch", "completed": True,
            "successes": 3, "errors": 2, "misses": 4, "cancelled": 1,
        }]}, import_exports([path]))

    def test_partial_block_is_excluded_and_duplicate_blocks_require_explicit_selection(self):
        partial = self.archive("partial.zip", "block_started")
        self.assertEqual({"blocks": [{
            "participant_id": "P01", "position": 1, "condition": "touch", "completed": False,
        }]}, import_exports([partial]))
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            import_exports([partial, partial])
