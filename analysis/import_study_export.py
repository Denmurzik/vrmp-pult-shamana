"""Convert exported experiment ZIPs to the block counters used by user_study.py."""

import argparse
import json
from pathlib import Path, PurePosixPath
import re
from statistics import median
from zipfile import BadZipFile, ZipFile


CONDITIONS = ("touch", "threshold", "dtw", "camera")
MEASURED_ROUND_NS = 60_000_000_000


def block_key(payload):
    participant = payload.get("participant_id")
    position = payload.get("position")
    condition = payload.get("condition")
    if not isinstance(participant, str) or not re.fullmatch(r"P(?:0[1-9]|1[0-2])", participant):
        raise ValueError("Expected an anonymous participant ID P01–P12")
    if type(position) is not int or not 1 <= position <= 4 or condition not in CONDITIONS:
        raise ValueError(f"Invalid position or condition for {participant}")
    return participant, position, condition


def read_trials(events, successes, misses):
    spawned = {}
    outcomes = {}
    for timestamp, payload in events:
        kind = payload.get("event_type")
        event = payload.get("event_payload")
        if kind not in ("spirit_spawned", "spirit_resolved", "spirit_missed", "command_cancelled"):
            continue
        if not isinstance(event, dict):
            return None
        if kind == "command_cancelled":
            if event.get("reverted_success") is not False:
                return None
            continue

        round_index = payload.get("round_index")
        spirit_id = event.get("spirit_id")
        if type(round_index) is not int or not 0 <= round_index < 3 or type(spirit_id) is not int:
            return None
        if type(timestamp) is not int or timestamp < 0:
            return None
        key = round_index, spirit_id
        if kind == "spirit_spawned":
            if key in spawned:
                return None
            spawned[key] = timestamp
        else:
            if key not in spawned or key in outcomes or timestamp < spawned[key]:
                return None
            outcomes[key] = (timestamp - spawned[key]) / 1_000_000 if kind == "spirit_resolved" else None

    times = [outcomes[key] for key in spawned if key in outcomes]
    if sum(value is not None for value in times) != successes or times.count(None) != misses:
        return None
    return [{"success_ms": value} for value in times]


def measured_delays(detections, round_starts, round_ends, condition):
    windows = [
        (start, round_ends[index])
        for index, start in round_starts.items()
        if index in round_ends and start < round_ends[index]
    ]
    delays = []
    for detection in detections:
        if detection.get("recognizer") != condition:
            continue
        end = detection.get("t_end_ns")
        emit = detection.get("t_emit_ns")
        if type(end) is not int or type(emit) is not int or end < 0:
            continue
        if any(start <= end <= emit <= stop for start, stop in windows):
            delays.append((emit - end) / 1_000_000)
    return delays


def read_block(lines):
    identity = None
    finished = None
    measured_events = []
    detections = []
    round_starts, round_ends = {}, {}
    for line in lines:
        if not line.strip():
            continue
        event = json.loads(line)
        if not isinstance(event, dict):
            raise ValueError("Expected a JSON event object")
        kind = event.get("type")
        source = event.get("source")
        payload = event.get("payload")
        if source == "recognizer" and kind == "detected" and isinstance(payload, dict):
            detections.append(payload)
        if source != "experiment" or kind not in (
            "block_started", "block_ended", "game_event", "round_started", "round_ended",
        ):
            continue
        if not isinstance(payload, dict):
            raise ValueError("Expected a block event payload")
        key = block_key(payload)
        if identity is not None and key != identity:
            raise ValueError("One event log contains conflicting block identities")
        identity = key
        if payload.get("is_training") is False:
            timestamp = event.get("t_ns")
            if kind == "game_event":
                measured_events.append((timestamp, payload))
            if kind in ("round_started", "round_ended"):
                index = payload.get("round_index")
                if type(index) is int and 0 <= index < 3 and type(timestamp) is int and timestamp >= 0:
                    boundaries = round_starts if kind == "round_started" else round_ends
                    if index in boundaries:
                        raise ValueError(f"Repeated measured {kind} for round {index + 1}")
                    boundaries[index] = timestamp
        if kind == "block_ended":
            if finished is not None:
                raise ValueError("One event log contains repeated block results")
            finished = payload

    if identity is None:
        raise ValueError("No experiment block events found")
    participant, position, condition = identity
    short_round = any(
        round_ends[index] - start < MEASURED_ROUND_NS
        for index, start in round_starts.items()
        if index in round_ends
    )
    completed = finished is not None and finished.get("rounds_completed") == 3 and not short_round
    block = {"participant_id": participant, "position": position, "condition": condition, "completed": completed}
    if completed:
        for target, source in (
            ("successes", "score"), ("errors", "errors"), ("misses", "misses"), ("cancelled", "cancelled"),
        ):
            value = finished.get(source)
            if type(value) is not int or value < 0:
                raise ValueError(f"Invalid {source} counter for {participant}, position {position}")
            block[target] = value
        trials = read_trials(measured_events, block["successes"], block["misses"])
        if trials:
            block["trials"] = trials
        delays = measured_delays(detections, round_starts, round_ends, condition)
        if delays:
            block["gesture_latency_ms"] = median(delays)
    return block


def add_questionnaires(blocks, questionnaires):
    if not isinstance(questionnaires, list):
        raise ValueError("Expected a JSON array of questionnaires")
    by_key = {block_key(block): block for block in blocks}
    seen = set()
    answer_fields = {"tlx", "convenience", "control", "fatigue", "false_positives"}
    allowed = answer_fields | {"participant_id", "position", "condition"}
    for row in questionnaires:
        if not isinstance(row, dict):
            raise ValueError("Expected a questionnaire object")
        if row.keys() - allowed:
            raise ValueError("Unsupported questionnaire field. Use only anonymous identifiers and numeric answers")
        key = block_key(row)
        if key in seen:
            raise ValueError(f"Duplicate questionnaire for {key}")
        if key not in by_key:
            raise ValueError(f"No matching block for questionnaire {key}")
        seen.add(key)
        for name in sorted(answer_fields & row.keys()):
            answer = row[name]
            if name == "tlx" and answer is not None:
                if not isinstance(answer, list) or not all(item is None or type(item) in (int, float) for item in answer):
                    raise ValueError(f"Expected numeric answers for {name} in questionnaire {key}")
            elif answer is not None and type(answer) is not int:
                raise ValueError(f"Expected numeric answers for {name} in questionnaire {key}")
            by_key[key][name] = answer


def import_exports(paths, questionnaires=None):
    blocks = []
    positions, conditions = set(), set()
    for path in paths:
        with ZipFile(path) as archive:
            members = []
            for entry in archive.infolist():
                parts = PurePosixPath(entry.filename).parts
                if len(parts) == 4 and parts[:2] == ("data", "experiment") and parts[-1] == "events.jsonl":
                    members.append(entry)
            if not members:
                raise ValueError(f"{path}: no experiment event logs")
            for entry in members:
                with archive.open(entry) as stream:
                    try:
                        block = read_block(stream)
                    except ValueError as exc:
                        raise ValueError(f"{path}/{entry.filename}: {exc}") from exc
                participant, position, condition = block_key(block)
                if (participant, position) in positions or (participant, condition) in conditions:
                    raise ValueError(f"Duplicate block for {participant}; select one export per position and condition")
                positions.add((participant, position))
                conditions.add((participant, condition))
                blocks.append(block)
    if questionnaires is not None:
        add_questionnaires(blocks, questionnaires)
    return {"blocks": sorted(blocks, key=lambda row: (row["participant_id"], row["position"]))}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exports", type=Path, nargs="+")
    parser.add_argument("--questionnaires", type=Path, help="Anonymous questionnaire answers as a JSON array")
    args = parser.parse_args()
    try:
        questionnaires = None
        if args.questionnaires is not None:
            questionnaires = json.loads(args.questionnaires.read_text(encoding="utf-8"))
            if questionnaires is None:
                raise ValueError("Expected a JSON array of questionnaires")
        result = import_exports(args.exports, questionnaires)
    except (OSError, ValueError, BadZipFile) as exc:
        parser.error(str(exc))
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
