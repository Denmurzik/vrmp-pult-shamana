"""Aggregate offline :bench CSV outputs into JSON summaries and matplotlib charts."""

from __future__ import annotations

import argparse
from collections import defaultdict
import json
from math import isfinite
from pathlib import Path
from typing import Any

import pandas as pd


GESTURES = ("CATCH", "BANISH", "CANCEL")
SPEEDS = ("slow", "normal", "fast")
RECOGNIZER_ORDER = ("touch", "threshold", "dtw", "camera")
MODE_ORDER = ("standard", "personal", "loso")

REQUIRED_METRICS_COLS = {
    "recognizer", "mode", "class", "tp", "fp", "fn",
    "precision", "recall", "f1", "fp_per_min", "null_duration_min",
    "latency_median_ms", "latency_p95_ms",
    "end_to_label_median_ms", "end_to_label_p95_ms",
    "cpu_mean_us", "cpu_p95_us", "total_frames",
}

PALETTE = {
    "bg": "#141118",
    "card": "#1E1926",
    "grid": "#3A3147",
    "text": "#E9E2EE",
    "muted": "#C9C1D2",
    "primary": "#D8B9FF",
    "tertiary": "#F3C26B",
    "error": "#FFB4AB",
    "mint": "#7AD7B6",
    "blue": "#8EC5FF",
}

RECOGNIZER_COLORS = {
    "touch": "#8EC5FF",
    "threshold": "#F3C26B",
    "dtw": "#D8B9FF",
    "dtw (personal)": "#D8B9FF",
    "dtw (loso)": "#9E78D9",
    "camera": "#7AD7B6",
}


def _finite_float(value: Any, field: str) -> float:
    num = float(value)
    if not isfinite(num):
        raise ValueError(f"Non-finite numeric value for {field}: {value!r}")
    return num


def _discover_run_dirs(inputs: list[Path]) -> list[Path]:
    found: list[Path] = []
    seen: set[Path] = set()
    for raw in inputs:
        path = raw.resolve()
        if not path.exists():
            raise ValueError(f"Input path does not exist: {raw}")
        if path.is_file() and path.name == "metrics.csv":
            candidates = [path.parent]
        elif path.is_dir():
            candidates = sorted({p.parent for p in path.rglob("metrics.csv")})
        else:
            candidates = []
        for candidate in candidates:
            if candidate not in seen:
                seen.add(candidate)
                found.append(candidate)
    if not found:
        raise ValueError("No metrics.csv files found in input paths")
    return found


def _load_confusion(path: Path) -> dict[str, dict[str, int]] | None:
    if not path.exists():
        return None
    df = pd.read_csv(path)
    if "true_class" not in df.columns:
        raise ValueError(f"Missing true_class column in {path}")
    pred_cols = [c for c in df.columns if c != "true_class"]
    matrix: dict[str, dict[str, int]] = {}
    for _, row in df.iterrows():
        true_cls = str(row["true_class"])
        matrix[true_cls] = {col: int(row[col]) for col in pred_cols}
    return matrix


def _load_speed(path: Path) -> dict[str, dict[str, Any]]:
    if not path.exists():
        return {}
    df = pd.read_csv(path)
    result: dict[str, dict[str, Any]] = {}
    for _, row in df.iterrows():
        speed = str(row["speed"]).strip().lower()
        result[speed] = {
            "support": int(row["support"]),
            "tp": int(row["tp"]),
            "fp": int(row["fp"]),
            "fn": int(row["fn"]),
            "precision": _finite_float(row["precision"], "speed.precision"),
            "recall": _finite_float(row["recall"], "speed.recall"),
            "f1": _finite_float(row["f1"], "speed.f1"),
        }
    return result


def load_bench_run(run_dir: Path) -> dict[str, Any]:
    metrics_path = run_dir / "metrics.csv"
    df = pd.read_csv(metrics_path)
    missing = REQUIRED_METRICS_COLS - set(df.columns)
    if missing:
        raise ValueError(f"Missing required columns in {metrics_path}: {sorted(missing)}")
    if df.empty:
        raise ValueError(f"Empty metrics.csv in {run_dir}")

    recognizer = str(df.iloc[0]["recognizer"]).strip().lower()
    mode = str(df.iloc[0]["mode"]).strip().lower()

    per_class: dict[str, dict[str, Any]] = {}
    macro: dict[str, Any] | None = None
    for _, row in df.iterrows():
        cls = str(row["class"]).strip().upper()
        entry = {
            "tp": int(row["tp"]),
            "fp": int(row["fp"]),
            "fn": int(row["fn"]),
            "precision": _finite_float(row["precision"], f"{cls}.precision"),
            "recall": _finite_float(row["recall"], f"{cls}.recall"),
            "f1": _finite_float(row["f1"], f"{cls}.f1"),
        }
        if cls == "MACRO":
            macro = entry
        else:
            per_class[cls] = entry

    if macro is None:
        raise ValueError(f"Missing MACRO row in {metrics_path}")

    first = df.iloc[0]
    meta_path = run_dir / "run_meta.json"
    meta: dict[str, Any] = {}
    if meta_path.exists():
        loaded_meta = json.loads(meta_path.read_text(encoding="utf-8"))
        if not isinstance(loaded_meta, dict):
            raise ValueError(f"run_meta.json must be a JSON object: {meta_path}")
        meta = loaded_meta

    is_sweep = "param_name" in meta and "param_value" in meta
    display_label = f"{recognizer} ({mode})" if recognizer == "dtw" or mode != "standard" else recognizer

    return {
        "run_name": run_dir.name,
        "recognizer": recognizer,
        "mode": mode,
        "display_label": display_label,
        "per_class": per_class,
        "macro": macro,
        "fp_per_min": _finite_float(first["fp_per_min"], "fp_per_min"),
        "null_duration_min": _finite_float(first["null_duration_min"], "null_duration_min"),
        "latency_median_ms": _finite_float(first["latency_median_ms"], "latency_median_ms"),
        "latency_p95_ms": _finite_float(first["latency_p95_ms"], "latency_p95_ms"),
        "end_to_label_median_ms": _finite_float(first["end_to_label_median_ms"], "end_to_label_median_ms"),
        "end_to_label_p95_ms": _finite_float(first["end_to_label_p95_ms"], "end_to_label_p95_ms"),
        "cpu_mean_us": _finite_float(first["cpu_mean_us"], "cpu_mean_us"),
        "cpu_p95_us": _finite_float(first["cpu_p95_us"], "cpu_p95_us"),
        "total_frames": int(first["total_frames"]),
        "by_speed": _load_speed(run_dir / "speed_f1.csv"),
        "confusion_matrix": _load_confusion(run_dir / "confusion_matrix.csv"),
        "is_sweep": is_sweep,
        "synthetic_fixture": bool(meta.get("synthetic_fixture", False)),
        "meta": meta,
    }


def _run_sort_key(run: dict[str, Any]) -> tuple[int, int, str]:
    rec_idx = RECOGNIZER_ORDER.index(run["recognizer"]) if run["recognizer"] in RECOGNIZER_ORDER else 99
    mode_idx = MODE_ORDER.index(run["mode"]) if run["mode"] in MODE_ORDER else 99
    return (rec_idx, mode_idx, run["run_name"])


def _find_run(primary_runs: list[dict[str, Any]], recognizer: str, mode: str | None = None) -> dict[str, Any] | None:
    for run in primary_runs:
        if run["recognizer"] == recognizer and (mode is None or run["mode"] == mode):
            return run
    return None


def _speed_spread(run: dict[str, Any]) -> float | None:
    vals = [run["by_speed"][sp]["f1"] for sp in SPEEDS if sp in run["by_speed"]]
    if len(vals) < 2:
        return None
    return max(vals) - min(vals)


def _compute_hypotheses(primary_runs: list[dict[str, Any]]) -> dict[str, Any]:
    threshold = _find_run(primary_runs, "threshold")
    dtw_personal = _find_run(primary_runs, "dtw", "personal") or _find_run(primary_runs, "dtw")
    dtw_loso = _find_run(primary_runs, "dtw", "loso")
    camera = _find_run(primary_runs, "camera")

    h1 = None
    if threshold and dtw_personal and "CATCH" in threshold["per_class"] and "CATCH" in dtw_personal["per_class"]:
        t_f1 = threshold["per_class"]["CATCH"]["f1"]
        d_f1 = dtw_personal["per_class"]["CATCH"]["f1"]
        h1 = {
            "threshold_catch_f1": t_f1,
            "dtw_catch_f1": d_f1,
            "delta_f1_threshold_minus_dtw": t_f1 - d_f1,
            "threshold_latency_median_ms": threshold["latency_median_ms"],
            "dtw_latency_median_ms": dtw_personal["latency_median_ms"],
            "delta_latency_ms_dtw_minus_threshold": dtw_personal["latency_median_ms"] - threshold["latency_median_ms"],
        }

    h2 = None
    if threshold and dtw_personal and "BANISH" in threshold["per_class"] and "BANISH" in dtw_personal["per_class"]:
        t_f1 = threshold["per_class"]["BANISH"]["f1"]
        d_f1 = dtw_personal["per_class"]["BANISH"]["f1"]
        h2 = {
            "dtw_banish_f1": d_f1,
            "threshold_banish_f1": t_f1,
            "delta_f1_dtw_minus_threshold": d_f1 - t_f1,
            "dtw_speed_spread": _speed_spread(dtw_personal),
            "threshold_speed_spread": _speed_spread(threshold),
        }

    h3 = None
    if dtw_personal and dtw_loso and dtw_personal is not dtw_loso:
        per_class_delta = {
            g: dtw_personal["per_class"][g]["f1"] - dtw_loso["per_class"][g]["f1"]
            for g in GESTURES
            if g in dtw_personal["per_class"] and g in dtw_loso["per_class"]
        }
        h3 = {
            "personal_macro_f1": dtw_personal["macro"]["f1"],
            "loso_macro_f1": dtw_loso["macro"]["f1"],
            "delta_macro_f1": dtw_personal["macro"]["f1"] - dtw_loso["macro"]["f1"],
            "per_class_delta_f1": per_class_delta,
        }

    h4 = None
    if camera:
        h4 = {
            "camera_fp_per_min": camera["fp_per_min"],
            "camera_macro_recall": camera["macro"]["recall"],
            "camera_latency_median_ms": camera["latency_median_ms"],
            "camera_end_to_label_median_ms": camera["end_to_label_median_ms"],
            "threshold_fp_per_min": threshold["fp_per_min"] if threshold else None,
            "threshold_macro_recall": threshold["macro"]["recall"] if threshold else None,
            "threshold_latency_median_ms": threshold["latency_median_ms"] if threshold else None,
            "dtw_fp_per_min": dtw_personal["fp_per_min"] if dtw_personal else None,
            "dtw_macro_recall": dtw_personal["macro"]["recall"] if dtw_personal else None,
            "dtw_latency_median_ms": dtw_personal["latency_median_ms"] if dtw_personal else None,
        }

    return {
        "h1_catch_threshold_vs_dtw": h1,
        "h2_banish_dtw_vs_threshold": h2,
        "h3_dtw_personal_vs_loso": h3,
        "h4_camera_vs_imu": h4,
    }


def _aggregate_sweeps(sweep_runs: list[dict[str, Any]]) -> list[dict[str, Any]]:
    grouped: dict[tuple[str, str, str, str], list[dict[str, Any]]] = defaultdict(list)
    for run in sweep_runs:
        meta = run["meta"]
        group = str(meta.get("sweep_group", f"{run['recognizer']}_{meta['param_name']}"))
        key = (group, run["recognizer"], run["mode"], str(meta["param_name"]))
        grouped[key].append(run)

    sweeps: list[dict[str, Any]] = []
    for (group, recognizer, mode, param_name), items in sorted(grouped.items()):
        points = []
        for run in items:
            raw_val = run["meta"]["param_value"]
            val = _finite_float(raw_val, f"sweep.{param_name}")
            points.append({
                "param_value": val,
                "macro_f1": run["macro"]["f1"],
                "fp_per_min": run["fp_per_min"],
                "latency_median_ms": run["latency_median_ms"],
                "per_class_f1": {g: run["per_class"][g]["f1"] for g in GESTURES if g in run["per_class"]},
            })
        points.sort(key=lambda p: p["param_value"])
        sweeps.append({
            "sweep_group": group,
            "recognizer": recognizer,
            "mode": mode,
            "param_name": param_name,
            "points": points,
        })
    return sweeps


def analyze_runs(inputs: list[Path]) -> dict[str, Any]:
    run_dirs = _discover_run_dirs(inputs)
    loaded = [load_bench_run(d) for d in run_dirs]
    any_synthetic = any(r["synthetic_fixture"] for r in loaded)

    primary_runs = sorted([r for r in loaded if not r["is_sweep"]], key=_run_sort_key)
    sweep_runs = [r for r in loaded if r["is_sweep"]]

    return {
        "synthetic_fixture": any_synthetic,
        "data_source": "SYNTHETIC_TEST_FIXTURES" if any_synthetic else "REAL_BENCHMARK",
        "runs_total": len(loaded),
        "primary_runs": primary_runs,
        "hypotheses": _compute_hypotheses(primary_runs),
        "param_sweeps": _aggregate_sweeps(sweep_runs),
    }


def _style_figure(fig, axes, title: str, synthetic: bool) -> None:
    fig.patch.set_facecolor(PALETTE["bg"])
    ax_list = axes if isinstance(axes, (list, tuple)) else [axes]
    for ax in ax_list:
        ax.set_facecolor(PALETTE["card"])
        ax.tick_params(colors=PALETTE["text"], labelsize=10)
        ax.xaxis.label.set_color(PALETTE["text"])
        ax.yaxis.label.set_color(PALETTE["text"])
        ax.title.set_color(PALETTE["text"])
        for spine in ax.spines.values():
            spine.set_color(PALETTE["grid"])
        ax.grid(color=PALETTE["grid"], alpha=0.55, linestyle="--", linewidth=0.7)
    full_title = f"{title}  [TEST FIXTURES — NOT REAL DATA]" if synthetic else title
    fig.suptitle(full_title, color=PALETTE["error"] if synthetic else PALETTE["text"], fontsize=13, fontweight="bold")


def _color_for_run(run: dict[str, Any]) -> str:
    return RECOGNIZER_COLORS.get(run["display_label"], RECOGNIZER_COLORS.get(run["recognizer"], PALETTE["primary"]))


def render_plots(summary: dict[str, Any], plots_dir: Path) -> list[Path]:
    import matplotlib
    matplotlib.use("Agg")
    from matplotlib import pyplot as plt
    import numpy as np

    plots_dir.mkdir(parents=True, exist_ok=True)
    primary = summary["primary_runs"]
    synthetic = bool(summary.get("synthetic_fixture", False))
    written: list[Path] = []

    # 1. F1 by gesture (H1, H2)
    out1 = plots_dir / "f1_by_gesture.png"
    fig, ax = plt.subplots(figsize=(9, 4.8), layout="constrained")
    x = np.arange(len(GESTURES))
    width = 0.72 / max(1, len(primary))
    for idx, run in enumerate(primary):
        vals = [run["per_class"].get(g, {}).get("f1", 0.0) for g in GESTURES]
        offset = (idx - (len(primary) - 1) / 2.0) * width
        bars = ax.bar(x + offset, vals, width=width * 0.92, label=run["display_label"], color=_color_for_run(run))
        for bar, val in zip(bars, vals):
            ax.text(
                bar.get_x() + bar.get_width() / 2.0,
                val + 0.015,
                f"{val:.2f}",
                ha="center",
                va="bottom",
                color=PALETTE["text"],
                fontsize=8,
            )
    ax.set_xticks(x, ["CATCH (рывок)", "BANISH (круг)", "CANCEL (отмена)"])
    ax.set_ylabel("F1-мера")
    ax.set_ylim(0, 1.12)
    if primary:
        ax.legend(facecolor=PALETTE["card"], edgecolor=PALETTE["grid"], labelcolor=PALETTE["text"], fontsize=9)
    _style_figure(fig, ax, "Офлайн-бенчмарк: F1 по жестам (H1, H2)", synthetic)
    fig.savefig(out1, dpi=160)
    plt.close(fig)
    written.append(out1)

    # 2. F1 by speed (H2)
    out2 = plots_dir / "f1_by_speed.png"
    fig, ax = plt.subplots(figsize=(9, 4.8), layout="constrained")
    sx = np.arange(len(SPEEDS))
    for run in primary:
        if not run["by_speed"]:
            continue
        vals = [run["by_speed"].get(sp, {}).get("f1", 0.0) for sp in SPEEDS]
        ax.plot(sx, vals, marker="o", linewidth=2.2, label=run["display_label"], color=_color_for_run(run))
    ax.set_xticks(sx, ["Медленно (slow)", "Нормально (normal)", "Быстро (fast)"])
    ax.set_ylabel("F1-мера")
    ax.set_ylim(0, 1.08)
    if ax.lines:
        ax.legend(facecolor=PALETTE["card"], edgecolor=PALETTE["grid"], labelcolor=PALETTE["text"], fontsize=9)
    _style_figure(fig, ax, "Устойчивость к скорости жеста (H2)", synthetic)
    fig.savefig(out2, dpi=160)
    plt.close(fig)
    written.append(out2)

    # 3. Null-stream FP/min & latency (H4)
    out3 = plots_dir / "fp_and_latency.png"
    fig, (ax_fp, ax_lat) = plt.subplots(1, 2, figsize=(10.5, 4.8), layout="constrained")
    labels = [r["display_label"] for r in primary]
    colors = [_color_for_run(r) for r in primary]
    y = np.arange(len(primary))
    fps = [r["fp_per_min"] for r in primary]
    lats = [r["latency_median_ms"] for r in primary]
    ax_fp.barh(y, fps, color=colors)
    ax_fp.set_yticks(y, labels)
    ax_fp.set_xlabel("FP / мин (нулевой поток)")
    ax_fp.set_title("Ложные срабатывания (меньше — лучше)")
    for yi, val in zip(y, fps):
        ax_fp.text(val + 0.03, yi, f"{val:.2f}", va="center", color=PALETTE["text"], fontsize=9)

    ax_lat.barh(y, lats, color=colors)
    ax_lat.set_yticks(y, labels)
    ax_lat.set_xlabel("Медианная задержка, мс")
    ax_lat.set_title("Задержка распознавания (меньше — лучше)")
    for yi, val in zip(y, lats):
        ax_lat.text(val + 3.0, yi, f"{val:.0f} мс", va="center", color=PALETTE["text"], fontsize=9)
    _style_figure(fig, (ax_fp, ax_lat), "Ложные срабатывания и задержка (H4)", synthetic)
    fig.savefig(out3, dpi=160)
    plt.close(fig)
    written.append(out3)

    # 4. DTW Personal vs LOSO (H3)
    out4 = plots_dir / "dtw_personal_vs_loso.png"
    fig, ax = plt.subplots(figsize=(8.5, 4.6), layout="constrained")
    dtw_p = _find_run(primary, "dtw", "personal")
    dtw_l = _find_run(primary, "dtw", "loso")
    categories = ["CATCH", "BANISH", "CANCEL", "MACRO"]
    cx = np.arange(len(categories))
    if dtw_p and dtw_l:
        p_vals = [dtw_p["per_class"][c]["f1"] if c != "MACRO" else dtw_p["macro"]["f1"] for c in categories]
        l_vals = [dtw_l["per_class"][c]["f1"] if c != "MACRO" else dtw_l["macro"]["f1"] for c in categories]
        w = 0.34
        b1 = ax.bar(cx - w / 2, p_vals, width=w, label="DTW Personal (калибровка)", color=PALETTE["primary"])
        b2 = ax.bar(cx + w / 2, l_vals, width=w, label="DTW LOSO (общие эталоны)", color=PALETTE["tertiary"])
        for bar, val in list(zip(b1, p_vals)) + list(zip(b2, l_vals)):
            ax.text(bar.get_x() + bar.get_width() / 2.0, val + 0.015, f"{val:.2f}", ha="center", color=PALETTE["text"], fontsize=9)
        ax.legend(facecolor=PALETTE["card"], edgecolor=PALETTE["grid"], labelcolor=PALETTE["text"], fontsize=9)
    else:
        ax.text(0.5, 0.5, "Нет пары прогонов DTW personal и loso", ha="center", va="center", color=PALETTE["muted"], transform=ax.transAxes)
    ax.set_xticks(cx, categories)
    ax.set_ylabel("F1-мера")
    ax.set_ylim(0, 1.12)
    _style_figure(fig, ax, "DTW: персональные эталоны vs общие LOSO (H3)", synthetic)
    fig.savefig(out4, dpi=160)
    plt.close(fig)
    written.append(out4)

    # 5. Parametric sweep
    out5 = plots_dir / "param_sweep.png"
    sweeps = summary.get("param_sweeps", [])
    fig, ax = plt.subplots(figsize=(8.8, 4.6), layout="constrained")
    sweep_colors = [PALETTE["primary"], PALETTE["tertiary"], PALETTE["mint"], PALETTE["blue"]]
    if sweeps:
        for idx, sweep in enumerate(sweeps):
            xs = [p["param_value"] for p in sweep["points"]]
            ys = [p["macro_f1"] for p in sweep["points"]]
            lbl = f"{sweep['recognizer']} ({sweep['param_name']})"
            ax.plot(xs, ys, marker="o", linewidth=2.2, label=lbl, color=sweep_colors[idx % len(sweep_colors)])
        ax.set_xlabel("Значение параметра")
        ax.set_ylabel("Macro F1")
        ax.set_ylim(0, 1.08)
        ax.legend(facecolor=PALETTE["card"], edgecolor=PALETTE["grid"], labelcolor=PALETTE["text"], fontsize=9)
    else:
        ax.text(0.5, 0.5, "Параметрические прогоны не переданы", ha="center", va="center", color=PALETTE["muted"], transform=ax.transAxes)
    _style_figure(fig, ax, "Параметрический прогон распознавателей", synthetic)
    fig.savefig(out5, dpi=160)
    plt.close(fig)
    written.append(out5)

    return written


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", nargs="+", type=Path, help="One or more :bench output directories (or parent root)")
    parser.add_argument("--out-json", type=Path, help="Write JSON summary to this file instead of stdout")
    parser.add_argument("--plots-dir", type=Path, help="Directory to render matplotlib PNG charts")
    args = parser.parse_args()

    try:
        summary = analyze_runs(args.inputs)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))

    if args.plots_dir:
        render_plots(summary, args.plots_dir)

    encoded = json.dumps(summary, ensure_ascii=False, indent=2, allow_nan=False)
    if args.out_json:
        args.out_json.parent.mkdir(parents=True, exist_ok=True)
        args.out_json.write_text(encoded + "\n", encoding="utf-8")
    else:
        print(encoded)


if __name__ == "__main__":
    main()
