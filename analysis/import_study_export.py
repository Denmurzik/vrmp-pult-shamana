"""Convert exported experiment ZIPs to the block counters used by user_study.py."""

import argparse
import json
from pathlib import Path, PurePosixPath
import re
from zipfile import BadZipFile, ZipFile


CONDITIONS = ("touch", "threshold", "dtw", "camera")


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


def read_block(lines):
    identity = None
    finished = None
    measured_events = []
    for line in lines:
        if not line.strip():
            continue
        event = json.loads(line)
        if not isinstance(event, dict):
            raise ValueError("Expected a JSON event object")
        kind = event.get("type")
        if event.get("source") != "experiment" or kind not in ("block_started", "block_ended", "game_event"):
            continue
        payload = event.get("payload")
        if not isinstance(payload, dict):
            raise ValueError("Expected a block event payload")
        key = block_key(payload)
        if identity is not None and key != identity:
            raise ValueError("One event log contains conflicting block identities")
        identity = key
        if kind == "game_event" and payload.get("is_training") is False:
            measured_events.append((event.get("t_ns"), payload))
        if kind == "block_ended":
            if finished is not None:
                raise ValueError("One event log contains repeated block results")
            finished = payload

    if identity is None:
        raise ValueError("No experiment block events found")
    participant, position, condition = identity
    completed = finished is not None and finished.get("rounds_completed") == 3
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
    return block


def import_exports(paths):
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
    return {"blocks": sorted(blocks, key=lambda row: (row["participant_id"], row["position"]))}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("exports", type=Path, nargs="+")
    args = parser.parse_args()
    try:
        result = import_exports(args.exports)
    except (OSError, ValueError, BadZipFile) as exc:
        parser.error(str(exc))
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
