"""Generate clearly-marked SYNTHETIC TEST FIXTURES for end-to-end pipeline verification.

WARNING: All files produced by this script are synthetic test fixtures generated from
a PRNG seed for software verification only. They are NOT real human study recordings
or real benchmark measurements, and MUST NEVER be committed to git as real data.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import random
from typing import Any


SYNTHETIC_WARNING = "SYNTHETIC TEST FIXTURE FOR PIPELINE VERIFICATION — NOT REAL HUMAN DATA"

WILLIAMS_SQUARE = (
    ("touch", "threshold", "camera", "dtw"),
    ("threshold", "dtw", "touch", "camera"),
    ("dtw", "camera", "threshold", "touch"),
    ("camera", "touch", "dtw", "threshold"),
)

METRICS_HEADER = (
    "recognizer,mode,class,tp,fp,fn,precision,recall,f1,"
    "fp_per_min,null_duration_min,latency_median_ms,latency_p95_ms,"
    "end_to_label_median_ms,end_to_label_p95_ms,cpu_mean_us,cpu_p95_us,total_frames"
)
CONFUSION_HEADER = "true_class,CATCH,BANISH,CANCEL,NONE"
SPEED_HEADER = "recognizer,mode,speed,support,tp,fp,fn,precision,recall,f1"


def _clamp(value: float, lo: float, hi: float) -> float:
    return max(lo, min(hi, value))


def _prf(tp: int, fp: int, fn: int) -> tuple[float, float, float]:
    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    f1 = (2.0 * precision * recall / (precision + recall)) if (precision + recall) else 0.0
    return precision, recall, f1


def _write_dataset_fixtures(dataset_dir: Path, rng: random.Random) -> list[str]:
    sessions: list[str] = []
    # Positive synthetic session
    pos_id = "fixture_p01_01"
    pos_dir = dataset_dir / pos_id
    pos_dir.mkdir(parents=True, exist_ok=True)
    (pos_dir / "meta.json").write_text(
        json.dumps(
            {
                "session_id": pos_id,
                "participant_id": "P01",
                "condition": "dataset",
                "seed": rng.randint(1, 99999),
                "device": "TEST_FIXTURE_SYNTHETIC",
                "app_version": "0.1.0-fixture",
                "synthetic_fixture": True,
                "warning": SYNTHETIC_WARNING,
            },
            ensure_ascii=False,
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )

    imu_lines = ["t_ns,ax,ay,az,gx,gy,gz,qw,qx,qy,qz"]
    for i in range(40):
        t_ns = 1_000_000_000 + i * 50_000_000
        ay = 9.0 if 4 <= i <= 7 else rng.uniform(-0.2, 0.2)
        gz = 3.6 if 20 <= i <= 25 else rng.uniform(-0.1, 0.1)
        imu_lines.append(
            f"{t_ns},{rng.uniform(-0.1, 0.1):.3f},{ay:.3f},{rng.uniform(-0.1, 0.1):.3f},"
            f"0.0,0.0,{gz:.3f},1.0,0.0,0.0,0.0"
        )
    (pos_dir / "imu.csv").write_text("\n".join(imu_lines) + "\n", encoding="utf-8")

    hand_cols = ["t_ns", "present"] + [f"{axis}{idx}" for idx in range(21) for axis in ("x", "y", "z")]
    hand_lines = [",".join(hand_cols)]
    hand_lines.append("1050000000,false" + "," * 63)
    coords = ",".join(f"{0.45 + 0.01 * idx:.2f},0.50,0.00" for idx in range(21))
    hand_lines.append(f"1200000000,true,{coords}")
    hand_lines.append("2100000000,false" + "," * 63)
    (pos_dir / "hand.csv").write_text("\n".join(hand_lines) + "\n", encoding="utf-8")

    labels_lines = [
        "t_start_ns,t_end_ns,gesture,speed",
        "1150000000,1400000000,CATCH,normal",
        "1950000000,2300000000,BANISH,normal",
    ]
    (pos_dir / "labels.csv").write_text("\n".join(labels_lines) + "\n", encoding="utf-8")
    sessions.append(pos_id)

    # Null-stream synthetic session
    null_id = "fixture_p01_null"
    null_dir = dataset_dir / null_id
    null_dir.mkdir(parents=True, exist_ok=True)
    (null_dir / "meta.json").write_text(
        json.dumps(
            {
                "session_id": null_id,
                "participant_id": "P01",
                "condition": "dataset",
                "seed": rng.randint(1, 99999),
                "device": "TEST_FIXTURE_SYNTHETIC",
                "app_version": "0.1.0-fixture",
                "synthetic_fixture": True,
                "warning": SYNTHETIC_WARNING,
            },
            ensure_ascii=False,
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
    null_imu = ["t_ns,ax,ay,az,gx,gy,gz,qw,qx,qy,qz"]
    for i in range(20):
        t_ns = 1_000_000_000 + i * 100_000_000
        null_imu.append(
            f"{t_ns},{rng.uniform(-0.3, 0.3):.3f},{rng.uniform(-0.3, 0.3):.3f},{rng.uniform(-0.3, 0.3):.3f},"
            f"{rng.uniform(-0.2, 0.2):.3f},{rng.uniform(-0.2, 0.2):.3f},{rng.uniform(-0.2, 0.2):.3f},"
            f"1.0,0.0,0.0,0.0"
        )
    (null_dir / "imu.csv").write_text("\n".join(null_imu) + "\n", encoding="utf-8")
    (null_dir / "labels.csv").write_text("t_start_ns,t_end_ns,gesture,speed\n", encoding="utf-8")
    sessions.append(null_id)
    return sessions


def _write_bench_run(
    run_dir: Path,
    *,
    recognizer: str,
    mode: str,
    counts: dict[str, tuple[int, int, int]],
    fp_per_min: float,
    latency_med: float,
    latency_p95: float,
    end_to_label_med: float,
    cpu_mean_us: float,
    speed_f1: dict[str, float],
    extra_meta: dict[str, Any] | None = None,
) -> None:
    run_dir.mkdir(parents=True, exist_ok=True)
    rows = [METRICS_HEADER]
    precs, recs, f1s = [], [], []
    total_tp = total_fp = total_fn = 0
    for cls in ("CATCH", "BANISH", "CANCEL"):
        tp, fp, fn = counts[cls]
        total_tp += tp
        total_fp += fp
        total_fn += fn
        p, r, f1 = _prf(tp, fp, fn)
        precs.append(p)
        recs.append(r)
        f1s.append(f1)
        rows.append(
            f"{recognizer},{mode},{cls},{tp},{fp},{fn},{p:.6f},{r:.6f},{f1:.6f},"
            f"{fp_per_min:.6f},40.000000,{latency_med:.6f},{latency_p95:.6f},"
            f"{end_to_label_med:.6f},{end_to_label_med + 30.0:.6f},"
            f"{cpu_mean_us:.6f},{cpu_mean_us * 1.45:.6f},120000"
        )
    macro_p = sum(precs) / 3.0
    macro_r = sum(recs) / 3.0
    macro_f1 = sum(f1s) / 3.0
    rows.append(
        f"{recognizer},{mode},MACRO,{total_tp},{total_fp},{total_fn},"
        f"{macro_p:.6f},{macro_r:.6f},{macro_f1:.6f},"
        f"{fp_per_min:.6f},40.000000,{latency_med:.6f},{latency_p95:.6f},"
        f"{end_to_label_med:.6f},{end_to_label_med + 30.0:.6f},"
        f"{cpu_mean_us:.6f},{cpu_mean_us * 1.45:.6f},120000"
    )
    (run_dir / "metrics.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")

    c_tp, c_fp, c_fn = counts["CATCH"]
    b_tp, b_fp, b_fn = counts["BANISH"]
    x_tp, x_fp, x_fn = counts["CANCEL"]
    cm_rows = [
        CONFUSION_HEADER,
        f"CATCH,{c_tp},{max(0, c_fn // 3)},0,{c_fn - max(0, c_fn // 3)}",
        f"BANISH,{max(0, b_fn // 3)},{b_tp},0,{b_fn - max(0, b_fn // 3)}",
        f"CANCEL,0,0,{x_tp},{x_fn}",
        f"NONE,{c_fp},{b_fp},{x_fp},0",
    ]
    (run_dir / "confusion_matrix.csv").write_text("\n".join(cm_rows) + "\n", encoding="utf-8")

    sp_rows = [SPEED_HEADER]
    for speed in ("slow", "normal", "fast"):
        val = _clamp(speed_f1[speed], 0.0, 1.0)
        support = 80
        tp = int(round(support * val))
        fn = support - tp
        fp = max(0, int(round(fn * 0.6)))
        p, r, f1 = _prf(tp, fp, fn)
        sp_rows.append(f"{recognizer},{mode},{speed},{support},{tp},{fp},{fn},{p:.6f},{r:.6f},{f1:.6f}")
    (run_dir / "speed_f1.csv").write_text("\n".join(sp_rows) + "\n", encoding="utf-8")

    meta = {
        "synthetic_fixture": True,
        "warning": SYNTHETIC_WARNING,
        "recognizer": recognizer,
        "mode": mode,
        **(extra_meta or {}),
    }
    (run_dir / "run_meta.json").write_text(
        json.dumps(meta, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )


def _write_bench_fixtures(bench_dir: Path, rng: random.Random) -> list[str]:
    runs: list[str] = []

    def jitter(base: float, span: float) -> float:
        return base + rng.uniform(-span, span)

    configs = [
        (
            "touch_standard", "touch", "standard",
            {"CATCH": (238, 1, 2), "BANISH": (236, 1, 4), "CANCEL": (239, 0, 1)},
            0.0, jitter(26.0, 2.0), jitter(44.0, 3.0), jitter(16.0, 1.5), 4.2,
            {"slow": 0.99, "normal": 0.99, "fast": 0.98},
        ),
        (
            "threshold_standard", "threshold", "standard",
            {"CATCH": (219, 14, 21), "BANISH": (166, 38, 74), "CANCEL": (224, 10, 16)},
            jitter(1.55, 0.15), jitter(68.0, 5.0), jitter(118.0, 8.0), jitter(48.0, 4.0), 11.5,
            {"slow": 0.64, "normal": 0.85, "fast": 0.77},
        ),
        (
            "dtw_personal", "dtw", "personal",
            {"CATCH": (216, 16, 24), "BANISH": (218, 14, 22), "CANCEL": (223, 11, 17)},
            jitter(0.85, 0.10), jitter(142.0, 7.0), jitter(208.0, 10.0), jitter(106.0, 6.0), 185.0,
            {"slow": 0.88, "normal": 0.92, "fast": 0.89},
        ),
        (
            "dtw_loso", "dtw", "loso",
            {"CATCH": (201, 22, 39), "BANISH": (198, 25, 42), "CANCEL": (212, 16, 28)},
            jitter(1.25, 0.12), jitter(148.0, 7.0), jitter(218.0, 10.0), jitter(112.0, 6.0), 205.0,
            {"slow": 0.81, "normal": 0.86, "fast": 0.82},
        ),
        (
            "camera_standard", "camera", "standard",
            {"CATCH": (188, 9, 52), "BANISH": (180, 12, 60), "CANCEL": (194, 8, 46)},
            jitter(0.22, 0.05), jitter(235.0, 10.0), jitter(345.0, 15.0), jitter(198.0, 8.0), 315.0,
            {"slow": 0.85, "normal": 0.86, "fast": 0.74},
        ),
    ]
    for name, rec, mode, counts, fp_m, lat_m, lat_p95, e2l, cpu, sp in configs:
        _write_bench_run(
            bench_dir / name,
            recognizer=rec,
            mode=mode,
            counts=counts,
            fp_per_min=max(0.0, fp_m),
            latency_med=lat_m,
            latency_p95=lat_p95,
            end_to_label_med=e2l,
            cpu_mean_us=cpu,
            speed_f1=sp,
        )
        runs.append(name)

    # Parametric sweep 1: DTW Sakoe-Chiba band width
    for band, tp_base in [(0.05, 198), (0.10, 212), (0.15, 220), (0.25, 217), (0.40, 210)]:
        name = f"sweep_dtw_band_{band:.2f}"
        _write_bench_run(
            bench_dir / name,
            recognizer="dtw",
            mode="personal",
            counts={
                "CATCH": (tp_base, 240 - tp_base - 6, 240 - tp_base),
                "BANISH": (tp_base - 2, 240 - tp_base - 4, 242 - tp_base),
                "CANCEL": (tp_base + 3, 240 - tp_base - 8, 237 - tp_base),
            },
            fp_per_min=0.80 + band * 0.4,
            latency_med=130.0 + band * 45.0,
            latency_p95=195.0 + band * 60.0,
            end_to_label_med=95.0 + band * 35.0,
            cpu_mean_us=140.0 + band * 180.0,
            speed_f1={"slow": 0.85, "normal": 0.90, "fast": 0.87},
            extra_meta={
                "sweep_group": "dtw_sakoe_chiba_band",
                "param_name": "band_width",
                "param_value": band,
            },
        )
        runs.append(name)

    # Parametric sweep 2: Threshold jerk peak (m/s^2)
    for peak, tp_base, fp_m in [(6.0, 206, 2.8), (8.0, 216, 1.9), (10.0, 220, 1.4), (12.0, 198, 0.8)]:
        name = f"sweep_threshold_peak_{peak:.1f}"
        _write_bench_run(
            bench_dir / name,
            recognizer="threshold",
            mode="standard",
            counts={
                "CATCH": (tp_base, int(fp_m * 10), 240 - tp_base),
                "BANISH": (165, 35, 75),
                "CANCEL": (222, 10, 18),
            },
            fp_per_min=fp_m,
            latency_med=66.0 + (peak - 6.0) * 1.5,
            latency_p95=115.0 + (peak - 6.0) * 2.0,
            end_to_label_med=46.0 + (peak - 6.0) * 1.2,
            cpu_mean_us=11.5,
            speed_f1={"slow": 0.64, "normal": 0.84, "fast": 0.76},
            extra_meta={
                "sweep_group": "threshold_jerk_peak",
                "param_name": "jerk_threshold_mps2",
                "param_value": peak,
            },
        )
        runs.append(name)

    return runs


def _write_study_fixtures(study_dir: Path, rng: random.Random) -> Path:
    study_dir.mkdir(parents=True, exist_ok=True)
    # Per-condition baseline parameters (time_ms early -> late, miss_prob, latency, tlx, ratings)
    profiles = {
        "touch": (820, 760, 0.04, 30, 22, 6, 6, 2),
        "threshold": (1480, 1180, 0.18, 72, 46, 4, 4, 4),
        "dtw": (1420, 1040, 0.12, 145, 41, 5, 5, 3),
        "camera": (1680, 1340, 0.22, 232, 54, 4, 4, 5),
    }

    blocks: list[dict[str, Any]] = []
    for p_idx in range(1, 13):
        pid = f"P{p_idx:02d}"
        row_order = WILLIAMS_SQUARE[(p_idx - 1) % 4]
        personal_factor = rng.uniform(0.90, 1.12)
        for pos, cond in enumerate(row_order, 1):
            t_early, t_late, miss_p, lat_base, tlx_base, conv_b, ctrl_b, fat_b = profiles[cond]
            trials = []
            successes = 0
            misses = 0
            for idx in range(12):
                frac = idx / 11.0
                expected_ms = (t_early + (t_late - t_early) * frac) * personal_factor
                # Slightly fewer misses in second half (learning effect)
                eff_miss_p = miss_p * (1.2 - 0.5 * frac)
                if rng.random() < eff_miss_p:
                    trials.append({"success_ms": None})
                    misses += 1
                else:
                    val = max(250, int(round(expected_ms + rng.gauss(0, 85))))
                    trials.append({"success_ms": val})
                    successes += 1
            tlx = [
                int(_clamp(round(tlx_base + rng.gauss(0, 8)), 5, 95))
                for _ in range(6)
            ]
            blocks.append({
                "participant_id": pid,
                "condition": cond,
                "position": pos,
                "completed": True,
                "successes": successes,
                "errors": max(0, int(round(misses * 0.7 + rng.uniform(0, 1.2)))),
                "misses": misses,
                "cancelled": rng.randint(0, 2) if cond != "touch" else 0,
                "false_positives": rng.randint(0, 3) if cond in ("threshold", "dtw") else (rng.randint(0, 1) if cond == "camera" else 0),
                "gesture_latency_ms": round(lat_base + rng.uniform(-10, 10), 1),
                "trials": trials,
                "tlx": tlx,
                "convenience": int(_clamp(round(conv_b + rng.uniform(-1, 1)), 1, 7)),
                "control": int(_clamp(round(ctrl_b + rng.uniform(-1, 1)), 1, 7)),
                "fatigue": int(_clamp(round(fat_b + rng.uniform(-1, 1)), 1, 7)),
            })

    payload = {
        "synthetic_fixture": True,
        "warning": SYNTHETIC_WARNING,
        "generator": "analysis/generate_test_fixtures.py",
        "blocks": blocks,
    }
    out_file = study_dir / "blocks.json"
    out_file.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return out_file


def generate_all(out_dir: Path, *, seed: int = 42) -> dict[str, Any]:
    out_dir.mkdir(parents=True, exist_ok=True)
    rng = random.Random(seed)
    dataset_sessions = _write_dataset_fixtures(out_dir / "dataset", rng)
    bench_runs = _write_bench_fixtures(out_dir / "bench", rng)
    study_file = _write_study_fixtures(out_dir / "study", rng)

    manifest = {
        "synthetic_fixture": True,
        "warning": SYNTHETIC_WARNING,
        "seed": seed,
        "dataset_sessions": dataset_sessions,
        "bench_runs": bench_runs,
        "study_blocks": str(study_file.relative_to(out_dir)).replace("\\", "/"),
    }
    (out_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    return manifest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True, help="Output directory (e.g. build/test-fixtures)")
    parser.add_argument("--seed", type=int, default=42, help="Deterministic PRNG seed (default: 42)")
    args = parser.parse_args()
    manifest = generate_all(args.out, seed=args.seed)
    print(json.dumps(manifest, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
