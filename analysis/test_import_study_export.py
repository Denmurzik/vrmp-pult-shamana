import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from import_study_export import import_exports, read_block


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

    def test_combines_anonymous_questionnaire_with_matching_export(self):
        path = self.archive(
            "complete.zip", "block_ended", score=3, errors=2, misses=4, cancelled=1, rounds_completed=3,
        )
        answers = {"tlx": [30, 20, 35, 20, 35, 10], "convenience": 6, "false_positives": 0}
        questionnaire = {"participant_id": "P01", "position": 1, "condition": "touch", **answers}
        block = import_exports([path], [questionnaire])["blocks"][0]
        self.assertEqual(3, block["successes"])
        self.assertEqual(answers, {name: block[name] for name in answers})

    def test_questionnaire_cannot_join_a_different_condition_or_override_a_counter(self):
        path = self.archive("partial.zip", "block_started")
        identity = {"participant_id": "P01", "position": 1, "condition": "touch"}
        with self.assertRaisesRegex(ValueError, "No matching block"):
            import_exports([path], [{**identity, "condition": "camera", "convenience": 5}])
        with self.assertRaisesRegex(ValueError, "Unsupported questionnaire field"):
            import_exports([path], [{**identity, "successes": 100}])
        with self.assertRaisesRegex(ValueError, "Expected numeric answers"):
            import_exports([path], [{**identity, "tlx": ["free text"]}])
        with self.assertRaisesRegex(ValueError, "Duplicate questionnaire"):
            import_exports([path], [identity, identity])

    def test_trial_times_follow_spawn_order_across_rounds_and_skip_training(self):
        block = self.block_with_trials()
        self.assertEqual(
            [{"success_ms": None}, {"success_ms": 200}, {"success_ms": 300}],
            block["trials"],
        )

    def test_successful_rollback_leaves_only_verified_block_totals(self):
        block = self.block_with_trials(successful_rollback=True)
        self.assertNotIn("trials", block)
        self.assertEqual(2, block["successes"])

    def test_missing_outcome_events_do_not_override_the_block_totals(self):
        block = self.block_with_trials(misses=2)
        self.assertNotIn("trials", block)
        self.assertEqual(2, block["misses"])

    def test_imports_median_recognizer_delay_only_during_measured_rounds(self):
        identity = {"participant_id": "P01", "position": 1, "condition": "dtw"}

        def experiment(kind, at, **fields):
            return json.dumps({
                "t_ns": at * 1_000_000, "source": "experiment", "type": kind,
                "payload": {**identity, **fields},
            })

        def detected(end, emit):
            return json.dumps({
                "t_ns": emit * 1_000_000, "source": "recognizer", "type": "detected",
                "payload": {"recognizer": "dtw", "t_end_ns": end * 1_000_000, "t_emit_ns": emit * 1_000_000},
            })

        lines = [
            experiment("round_started", 100, is_training=True, round_index=None),
            detected(110, 150),
            experiment("round_ended", 200, is_training=True, round_index=None),
            experiment("round_started", 300, is_training=False, round_index=0),
            detected(290, 330),
            detected(350, 370),
            detected(400, 460),
            experiment("round_ended", 60300, is_training=False, round_index=0),
            detected(60400, 60600),
            experiment("block_ended", 60700, score=0, misses=0, errors=0, cancelled=0, rounds_completed=3),
        ]
        self.assertEqual(40, read_block(lines)["gesture_latency_ms"])

    def test_explicitly_short_measured_round_excludes_block(self):
        identity = {"participant_id": "P01", "position": 1, "condition": "touch"}
        lines = [
            json.dumps({"source": "experiment", "type": kind, "t_ns": t_ns, "payload": {**identity, **fields}})
            for kind, t_ns, fields in (
                ("round_started", 0, {"is_training": False, "round_index": 0}),
                ("round_ended", 45_000_000_000, {"is_training": False, "round_index": 0}),
                ("block_ended", 180_000_000_000, {"score": 2, "misses": 1, "errors": 0, "cancelled": 0, "rounds_completed": 3}),
            )
        ]
        block = read_block(lines)
        self.assertFalse(block["completed"])
        self.assertNotIn("successes", block)

    def block_with_trials(self, *, successful_rollback=False, misses=1):
        identity = {"participant_id": "P01", "position": 1, "condition": "touch"}

        def event(kind, t_ms, **payload):
            return json.dumps({
                "t_ns": t_ms * 1_000_000, "source": "experiment", "type": kind,
                "payload": {**identity, **payload},
            })

        def game(kind, t_ms, round_index, *, training=False, **payload):
            return event(
                "game_event", t_ms, round_index=round_index, is_training=training,
                event_type=kind, event_payload=payload,
            )

        lines = [
            game("spirit_resolved", 1, None, training=True, spirit_id=1),
            game("spirit_spawned", 100, 0, spirit_id=1),
            game("spirit_spawned", 200, 0, spirit_id=2),
            game("spirit_resolved", 400, 0, spirit_id=2),
            game("spirit_missed", 500, 0, spirit_id=1),
            game("spirit_spawned", 600, 0, spirit_id=3),
            game("spirit_spawned", 1000, 1, spirit_id=1),
            game("spirit_resolved", 1300, 1, spirit_id=1),
        ]
        if successful_rollback:
            lines.append(game("command_cancelled", 1350, 1, reverted_success=True, command_id=7))
        lines.append(event("block_ended", 1400, score=2, errors=0, misses=misses, cancelled=0, rounds_completed=3))
        return read_block(lines)
