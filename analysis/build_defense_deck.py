"""Build a 16:9 defense .pptx deck and optional filled REPORT.md from analysis JSONs and PNG plots."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.util import Inches, Pt


DEFAULT_LABEL = "Данные эксперимента"
SYNTHETIC_LABEL = "ТЕСТОВЫЙ ПРОГОН (синтетические фикстуры)"
SYNTHETIC_BANNER = "DATA SOURCE: SYNTHETIC TEST FIXTURES — ТЕСТОВЫЙ ПРОГОН (НЕ РЕАЛЬНЫЕ ДАННЫЕ УЧАСТНИКОВ)"
REAL_BANNER = "Данные эксперимента (офлайн-бенчмарк :bench и пользовательский тест)"

# Project dark palette from docs/stage2-3/DESIGN_SYSTEM.md
C_BG = RGBColor(0x14, 0x11, 0x18)
C_CARD = RGBColor(0x1E, 0x19, 0x26)
C_CARD_HI = RGBColor(0x27, 0x21, 0x30)
C_OUTLINE = RGBColor(0x6A, 0x5F, 0x78)
C_PRIMARY = RGBColor(0xD8, 0xB9, 0xFF)
C_PRIMARY_DARK = RGBColor(0x3E, 0x1E, 0x6B)
C_TERTIARY = RGBColor(0xF3, 0xC2, 0x6B)
C_TEXT = RGBColor(0xE9, 0xE2, 0xEE)
C_MUTED = RGBColor(0xC9, 0xC1, 0xD2)
C_ERROR = RGBColor(0xFF, 0xB4, 0xAB)
C_ERROR_BG = RGBColor(0x5C, 0x18, 0x1D)

DEFAULT_TEMPLATE = Path(__file__).resolve().parent.parent / "docs" / "report" / "REPORT.md"


def _fmt_num(val: float | None, fmt: str = ".2f", suffix: str = "") -> str:
    if val is None:
        return "—"
    return f"{val:{fmt}}{suffix}"


def _fmt_p(val: float | None) -> str:
    if val is None:
        return "—"
    if val < 0.001:
        return "<0.001"
    return f"{val:.3f}"


def _set_slide_bg(slide, color: RGBColor) -> None:
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = color


def _add_card(slide, left, top, width, height, fill_color: RGBColor = C_CARD, border_color: RGBColor | None = C_OUTLINE):
    shape = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, left, top, width, height)
    shape.adjustments[0] = 0.06
    shape.fill.solid()
    shape.fill.fore_color.rgb = fill_color
    if border_color is not None:
        shape.line.color.rgb = border_color
        shape.line.width = Pt(1.0)
    else:
        shape.line.fill.background()
    return shape


def _add_textbox(
    slide,
    left,
    top,
    width,
    height,
    text: str,
    *,
    font_size: int = 14,
    bold: bool = False,
    color: RGBColor = C_TEXT,
    align: PP_ALIGN = PP_ALIGN.LEFT,
):
    box = slide.shapes.add_textbox(left, top, width, height)
    tf = box.text_frame
    tf.word_wrap = True
    tf.margin_left = Inches(0.06)
    tf.margin_right = Inches(0.06)
    tf.margin_top = Inches(0.04)
    tf.margin_bottom = Inches(0.04)
    p = tf.paragraphs[0]
    p.alignment = align
    run = p.add_run()
    run.text = text
    run.font.name = "Calibri"
    run.font.size = Pt(font_size)
    run.font.bold = bold
    run.font.color.rgb = color
    return box


def _add_bullets(slide, left, top, width, height, items: list[str], *, font_size: int = 14, color: RGBColor = C_TEXT):
    box = slide.shapes.add_textbox(left, top, width, height)
    tf = box.text_frame
    tf.word_wrap = True
    for idx, line in enumerate(items):
        p = tf.paragraphs[0] if idx == 0 else tf.add_paragraph()
        p.space_after = Pt(6)
        run = p.add_run()
        run.text = f"• {line}"
        run.font.name = "Calibri"
        run.font.size = Pt(font_size)
        run.font.color.rgb = color
    return box


def _add_header_and_footer(slide, title: str, subtitle: str, label: str, page: int, total: int, synthetic: bool) -> None:
    _set_slide_bg(slide, C_BG)
    _add_textbox(slide, Inches(0.55), Inches(0.28), Inches(9.5), Inches(0.5), title, font_size=24, bold=True, color=C_PRIMARY)
    if subtitle:
        _add_textbox(slide, Inches(0.55), Inches(0.76), Inches(9.8), Inches(0.32), subtitle, font_size=12, color=C_MUTED)
    if synthetic:
        badge = _add_card(slide, Inches(9.85), Inches(0.28), Inches(2.95), Inches(0.42), fill_color=C_ERROR_BG, border_color=C_ERROR)
        tf = badge.text_frame
        tf.vertical_anchor = MSO_ANCHOR.MIDDLE
        p = tf.paragraphs[0]
        p.alignment = PP_ALIGN.CENTER
        r = p.add_run()
        r.text = "СИНТЕТИЧЕСКИЕ ФИКСТУРЫ"
        r.font.name = "Calibri"
        r.font.size = Pt(10)
        r.font.bold = True
        r.font.color.rgb = C_ERROR

    _add_textbox(
        slide, Inches(0.55), Inches(7.05), Inches(10.5), Inches(0.32),
        f"Пульт шамана · ВРМП НГУ ФИТ 2026 · {label}",
        font_size=10, color=C_MUTED,
    )
    _add_textbox(
        slide, Inches(11.6), Inches(7.05), Inches(1.2), Inches(0.32),
        f"{page} / {total}",
        font_size=10, color=C_MUTED, align=PP_ALIGN.RIGHT,
    )


def _style_table(table, headers: list[str], rows: list[list[str]], *, font_size: int = 11) -> None:
    for c_idx, head in enumerate(headers):
        cell = table.cell(0, c_idx)
        cell.fill.solid()
        cell.fill.fore_color.rgb = C_CARD_HI
        cell.vertical_anchor = MSO_ANCHOR.MIDDLE
        p = cell.text_frame.paragraphs[0]
        p.alignment = PP_ALIGN.CENTER if c_idx > 0 else PP_ALIGN.LEFT
        r = p.add_run()
        r.text = head
        r.font.name = "Calibri"
        r.font.size = Pt(font_size)
        r.font.bold = True
        r.font.color.rgb = C_PRIMARY

    for r_idx, row in enumerate(rows, 1):
        bg = C_CARD if r_idx % 2 == 1 else C_BG
        for c_idx, val in enumerate(row):
            cell = table.cell(r_idx, c_idx)
            cell.fill.solid()
            cell.fill.fore_color.rgb = bg
            cell.vertical_anchor = MSO_ANCHOR.MIDDLE
            p = cell.text_frame.paragraphs[0]
            p.alignment = PP_ALIGN.CENTER if c_idx > 0 else PP_ALIGN.LEFT
            r = p.add_run()
            r.text = str(val)
            r.font.name = "Calibri"
            r.font.size = Pt(font_size)
            r.font.color.rgb = C_TEXT


def _add_plot_or_placeholder(slide, plots_dir: Path | None, filename: str, left, top, width, height) -> None:
    if plots_dir is not None and (plots_dir / filename).exists():
        slide.shapes.add_picture(str(plots_dir / filename), left, top, width=width, height=height)
    else:
        card = _add_card(slide, left, top, width, height, fill_color=C_CARD, border_color=C_OUTLINE)
        tf = card.text_frame
        tf.vertical_anchor = MSO_ANCHOR.MIDDLE
        p = tf.paragraphs[0]
        p.alignment = PP_ALIGN.CENTER
        r = p.add_run()
        r.text = f"График {filename} не найден"
        r.font.name = "Calibri"
        r.font.size = Pt(13)
        r.font.color.rgb = C_MUTED


def _evaluate_hypotheses_rows(offline: dict[str, Any] | None, study: dict[str, Any] | None) -> list[list[str]]:
    hyps = (offline or {}).get("hypotheses", {})
    h1 = hyps.get("h1_catch_threshold_vs_dtw")
    h2 = hyps.get("h2_banish_dtw_vs_threshold")
    h3 = hyps.get("h3_dtw_personal_vs_loso")
    h4 = hyps.get("h4_camera_vs_imu")

    if h1:
        h1_ok = h1["delta_f1_threshold_minus_dtw"] >= -0.02 and h1["delta_latency_ms_dtw_minus_threshold"] > 0
        h1_ev = f"ΔF1={h1['delta_f1_threshold_minus_dtw']:+.2f}, Δlat={h1['delta_latency_ms_dtw_minus_threshold']:+.0f} мс"
        h1_st = "Подтверждается" if h1_ok else "Не подтверждается"
    else:
        h1_ev, h1_st = "Нет данных", "Ожидает прогона"

    if h2:
        h2_ok = h2["delta_f1_dtw_minus_threshold"] > 0.03
        sp_d = _fmt_num(h2.get("dtw_speed_spread"))
        sp_t = _fmt_num(h2.get("threshold_speed_spread"))
        h2_ev = f"ΔF1(BANISH)={h2['delta_f1_dtw_minus_threshold']:+.2f}, разброс {sp_d} vs {sp_t}"
        h2_st = "Подтверждается" if h2_ok else "Не подтверждается"
    else:
        h2_ev, h2_st = "Нет данных", "Ожидает прогона"

    if h3:
        h3_ok = h3["delta_macro_f1"] > 0.01
        h3_ev = f"Personal {h3['personal_macro_f1']:.2f} vs LOSO {h3['loso_macro_f1']:.2f} ({h3['delta_macro_f1']:+.2f})"
        h3_st = "Подтверждается" if h3_ok else "Не подтверждается"
    else:
        h3_ev, h3_st = "Нет данных", "Ожидает прогона"

    if h4:
        t_fp = h4.get("threshold_fp_per_min")
        t_rec = h4.get("threshold_macro_recall")
        t_lat = h4.get("threshold_latency_median_ms")
        h4_ok = (
            t_fp is not None and h4["camera_fp_per_min"] < t_fp
            and t_rec is not None and h4["camera_macro_recall"] < t_rec
            and t_lat is not None and h4["camera_latency_median_ms"] > t_lat
        )
        h4_ev = (
            f"FP/мин {h4['camera_fp_per_min']:.2f}, R={h4['camera_macro_recall']:.2f}, "
            f"lat={h4['camera_latency_median_ms']:.0f} мс"
        )
        h4_st = "Подтверждается" if h4_ok else "Частично / нет"
    else:
        h4_ev, h4_st = "Нет данных", "Ожидает прогона"

    h5_list = ((study or {}).get("learning") or {}).get("h5", [])
    if h5_list:
        shrinks = [r["median_time_gap_shrink_ms"] for r in h5_list if r.get("median_time_gap_shrink_ms") is not None]
        if shrinks:
            avg_shrink = sum(shrinks) / len(shrinks)
            h5_ev = f"Ср. сокращение разрыва времени: {avg_shrink:+.0f} мс"
            h5_st = "Тенденция есть" if avg_shrink > 0 else "Разрыв не сократился"
        else:
            h5_ev, h5_st = "Недостаточно парных данных", "Ожидает прогона"
    else:
        h5_ev, h5_st = "Нет данных", "Ожидает прогона"

    return [
        ["H1", "Рывок: пороги ≥ DTW и быстрее", h1_ev, h1_st],
        ["H2", "Круг и скорость: DTW > пороги", h2_ev, h2_st],
        ["H3", "DTW Personal > LOSO", h3_ev, h3_st],
        ["H4", "Камера: ↓FP, ↓Recall, ↑Задержка", h4_ev, h4_st],
        ["H5", "Разрыв с тачем сокращается", h5_ev, h5_st],
    ]


def _render_report_markdown(
    template_path: Path,
    out_report: Path,
    offline: dict[str, Any] | None,
    study: dict[str, Any] | None,
    *,
    synthetic: bool,
    label: str,
) -> None:
    text = template_path.read_text(encoding="utf-8")
    banner = SYNTHETIC_BANNER if synthetic else f"{REAL_BANNER} ({label})"

    # Offline summary table
    primary = (offline or {}).get("primary_runs", [])
    if primary:
        lines = [
            "| Распознаватель | Macro F1 | CATCH F1 | BANISH F1 | CANCEL F1 | FP/мин | Задержка мед. (мс) | CPU ср. (мкс) |",
            "|---|---|---|---|---|---|---|---|",
        ]
        for run in primary:
            pc = run["per_class"]
            lines.append(
                f"| `{run['display_label']}` | {run['macro']['f1']:.3f} | "
                f"{_fmt_num(pc.get('CATCH', {}).get('f1'), '.3f')} | "
                f"{_fmt_num(pc.get('BANISH', {}).get('f1'), '.3f')} | "
                f"{_fmt_num(pc.get('CANCEL', {}).get('f1'), '.3f')} | "
                f"{run['fp_per_min']:.2f} | {run['latency_median_ms']:.1f} | {run['cpu_mean_us']:.1f} |"
            )
        offline_table = "\n".join(lines)
    else:
        offline_table = "_Данные офлайн-бенчмарка не переданы._"

    # Offline hypotheses summary bullets
    hyps = (offline or {}).get("hypotheses", {})
    h_bullets = []
    if hyps.get("h1_catch_threshold_vs_dtw"):
        h1 = hyps["h1_catch_threshold_vs_dtw"]
        h_bullets.append(
            f"- **H1 (CATCH):** threshold F1 = {h1['threshold_catch_f1']:.3f}, DTW F1 = {h1['dtw_catch_f1']:.3f} "
            f"(Δ = {h1['delta_f1_threshold_minus_dtw']:+.3f}); задержка threshold = {h1['threshold_latency_median_ms']:.1f} мс "
            f"против DTW = {h1['dtw_latency_median_ms']:.1f} мс."
        )
    if hyps.get("h2_banish_dtw_vs_threshold"):
        h2 = hyps["h2_banish_dtw_vs_threshold"]
        h_bullets.append(
            f"- **H2 (BANISH и скорость):** DTW F1 = {h2['dtw_banish_f1']:.3f} против threshold F1 = {h2['threshold_banish_f1']:.3f} "
            f"(Δ = {h2['delta_f1_dtw_minus_threshold']:+.3f}); разброс F1 по скоростям: DTW = {_fmt_num(h2.get('dtw_speed_spread'), '.3f')}, "
            f"threshold = {_fmt_num(h2.get('threshold_speed_spread'), '.3f')}."
        )
    if hyps.get("h3_dtw_personal_vs_loso"):
        h3 = hyps["h3_dtw_personal_vs_loso"]
        h_bullets.append(
            f"- **H3 (DTW personal vs LOSO):** personal Macro F1 = {h3['personal_macro_f1']:.3f}, "
            f"LOSO Macro F1 = {h3['loso_macro_f1']:.3f} (Δ = {h3['delta_macro_f1']:+.3f})."
        )
    if hyps.get("h4_camera_vs_imu"):
        h4 = hyps["h4_camera_vs_imu"]
        h_bullets.append(
            f"- **H4 (Камера vs IMU):** камера FP/мин = {h4['camera_fp_per_min']:.2f} "
            f"(threshold: {_fmt_num(h4.get('threshold_fp_per_min'))}, DTW: {_fmt_num(h4.get('dtw_fp_per_min'))}), "
            f"Macro Recall = {h4['camera_macro_recall']:.3f}, задержка = {h4['camera_latency_median_ms']:.1f} мс."
        )
    offline_hyps_md = "\n".join(h_bullets) if h_bullets else "_Сводка гипотез H1–H4 появится после прогона `:bench`._"

    # Study condition table
    by_cond = (study or {}).get("by_condition", {})
    metric_labels = [
        ("time_ms", "Медианное время на духа (мс)"),
        ("success_rate", "Доля успехов"),
        ("errors", "Ошибки"),
        ("false_positives", "Ложные срабатывания"),
        ("raw_tlx", "Нагрузка raw NASA-TLX"),
        ("convenience", "Удобство (1–7)"),
        ("control", "Ощущение контроля (1–7)"),
        ("fatigue", "Усталость (1–7)"),
    ]
    if by_cond:
        s_lines = [
            "| Метрика | n | Фридман χ² | p-value | W Кендалла |",
            "|---|---|---|---|---|",
        ]
        for key, title in metric_labels:
            item = by_cond.get(key)
            if not item:
                continue
            fr = item.get("friedman") or {}
            s_lines.append(
                f"| {title} | {item.get('n', 0)} | {_fmt_num(fr.get('statistic'))} | "
                f"{_fmt_p(fr.get('p'))} | {_fmt_num(fr.get('kendall_w'))} |"
            )
        study_cond_md = "\n".join(s_lines)
    else:
        study_cond_md = "_Данные пользовательского теста не переданы._"

    # Study H5 table
    h5_items = ((study or {}).get("learning") or {}).get("h5", [])
    if h5_items:
        h5_lines = [
            "| Условие | n (время) | Разрыв 1-я пол. (мс) | Разрыв 2-я пол. (мс) | Сокращение (мс) | p (Холм) |",
            "|---|---|---|---|---|---|",
        ]
        for row in h5_items:
            t_test = row.get("time_test") or {}
            h5_lines.append(
                f"| `{row['condition']}` | {row.get('time_n', 0)} | "
                f"{_fmt_num(row.get('median_time_gap_early_ms'), '.0f')} | "
                f"{_fmt_num(row.get('median_time_gap_late_ms'), '.0f')} | "
                f"{_fmt_num(row.get('median_time_gap_shrink_ms'), '+.0f')} | "
                f"{_fmt_p(t_test.get('p_holm'))} |"
            )
        study_h5_md = "\n".join(h5_lines)
    else:
        study_h5_md = "_Данные кривой обучения H5 не переданы._"

    # Hypotheses verdict table
    verdicts = _evaluate_hypotheses_rows(offline, study)
    v_lines = [
        "| Гипотеза | Суть | Наблюдаемый результат | Статус |",
        "|---|---|---|---|",
    ]
    for row in verdicts:
        v_lines.append(f"| **{row[0]}** | {row[1]} | {row[2]} | {row[3]} |")
    verdict_md = "\n".join(v_lines)

    # Conclusions
    if synthetic:
        conclusions = (
            "> **ВНИМАНИЕ (DATA SOURCE: SYNTHETIC TEST FIXTURES):** Данный отчёт сгенерирован на синтетических "
            "тестовых фикстурах для верификации конвейера анализа и вёрстки. Числа выше НЕ отражают реальные "
            "измерения на людях и подлежат замене результатами реального прогона `:bench` и `user_study.py`.\n\n"
            "- Конвейер анализа (`offline_bench.py`, `user_study.py`, `build_defense_deck.py`) воспроизводимо "
            "собирает таблицы, графики и презентацию защиты из единого формата данных.\n"
            "- Ограничения: для итоговой защиты требуется прогон на собранном датасете (≥ 8 участников) и "
            "протоколе пользовательского теста (`P01`–`P12`)."
        )
    else:
        conclusions = (
            "- Пороговый распознаватель даёт минимальную задержку и вычислительную нагрузку на простом жесте, "
            "но проигрывает DTW на траекторном жесте и при вариации скорости.\n"
            "- Персональная калибровка DTW повышает качество относительно общих эталонов (LOSO).\n"
            "- Камера снижает ложные срабатывания при движении телефона ценой большей задержки и чувствительности к кадру.\n"
            "- Ограничения: размер выборки (n = 12), одна модель смартфона, фиксированное освещение, без замера энергопотребления."
        )

    replacements = {
        "{{DATA_SOURCE_BANNER}}": banner,
        "{{OFFLINE_SUMMARY_TABLE}}": offline_table,
        "{{OFFLINE_HYPOTHESES_SUMMARY}}": offline_hyps_md,
        "{{STUDY_CONDITION_TABLE}}": study_cond_md,
        "{{STUDY_H5_TABLE}}": study_h5_md,
        "{{HYPOTHESES_VERDICT_TABLE}}": verdict_md,
        "{{CONCLUSIONS_SECTION}}": conclusions,
    }
    for marker, value in replacements.items():
        text = text.replace(marker, value)

    out_report.parent.mkdir(parents=True, exist_ok=True)
    out_report.write_text(text, encoding="utf-8")


def build_deck_and_report(
    *,
    offline_json: Path | None,
    study_json: Path | None,
    plots_dir: Path | None,
    out_pptx: Path,
    out_report: Path | None = None,
    template_path: Path = DEFAULT_TEMPLATE,
    label: str = DEFAULT_LABEL,
    synthetic_demo: bool = False,
) -> Path:
    offline = json.loads(offline_json.read_text(encoding="utf-8")) if offline_json and offline_json.exists() else None
    study = json.loads(study_json.read_text(encoding="utf-8")) if study_json and study_json.exists() else None

    detected_synthetic = bool((offline or {}).get("synthetic_fixture", False)) or bool((study or {}).get("synthetic_fixture", False))
    is_synthetic = synthetic_demo or detected_synthetic
    effective_label = SYNTHETIC_LABEL if is_synthetic else label

    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)
    blank = prs.slide_layouts[6]
    total_slides = 11

    # --- Slide 1: Title ---
    s1 = prs.slides.add_slide(blank)
    _set_slide_bg(s1, C_BG)
    _add_card(s1, Inches(0.65), Inches(0.85), Inches(12.03), Inches(5.75), fill_color=C_CARD, border_color=C_OUTLINE)
    _add_textbox(s1, Inches(1.1), Inches(1.35), Inches(11.0), Inches(0.45), "ВРМП · НГУ ФИТ · 2026 · RnD-проект", font_size=15, bold=True, color=C_TERTIARY)
    _add_textbox(s1, Inches(1.1), Inches(1.95), Inches(11.0), Inches(1.1), "Пульт шамана", font_size=46, bold=True, color=C_PRIMARY)
    _add_textbox(
        s1, Inches(1.1), Inches(3.05), Inches(10.8), Inches(1.0),
        "Окупается ли усложнение распознавания жестов?\nСравнение порогов IMU, DTW, камеры (MediaPipe) и тача в игре «Охота на духов»",
        font_size=20, color=C_TEXT,
    )
    _add_textbox(s1, Inches(1.1), Inches(4.55), Inches(10.8), Inches(0.45), "Команда: Денис, Александр, Максим, Марат", font_size=15, color=C_MUTED)
    badge_bg = C_ERROR_BG if is_synthetic else C_CARD_HI
    badge_border = C_ERROR if is_synthetic else C_TERTIARY
    badge_fg = C_ERROR if is_synthetic else C_TERTIARY
    badge = _add_card(s1, Inches(1.1), Inches(5.35), Inches(10.8), Inches(0.65), fill_color=badge_bg, border_color=badge_border)
    tf = badge.text_frame
    tf.vertical_anchor = MSO_ANCHOR.MIDDLE
    p = tf.paragraphs[0]
    p.alignment = PP_ALIGN.CENTER
    r = p.add_run()
    r.text = f"Источник данных: {effective_label}" + (" · DATA SOURCE: SYNTHETIC TEST FIXTURES" if is_synthetic else "")
    r.font.name = "Calibri"
    r.font.size = Pt(14)
    r.font.bold = True
    r.font.color.rgb = badge_fg

    # --- Slide 2: Research Question & Game Context ---
    s2 = prs.slides.add_slide(blank)
    _add_header_and_footer(s2, "Исследовательский вопрос и контекст", "Игра «Охота на духов» как контролируемая среда для сравнения способов ввода", effective_label, 2, total_slides, is_synthetic)
    _add_card(s2, Inches(0.55), Inches(1.25), Inches(12.23), Inches(1.35), fill_color=C_CARD_HI, border_color=C_PRIMARY)
    _add_textbox(
        s2, Inches(0.8), Inches(1.42), Inches(11.7), Inches(1.0),
        "Главный вопрос: даёт ли переход от простых пороговых правил к DTW или распознаванию руки через камеру "
        "реальный выигрыш по точности, ложным срабатываниям и скорости реакции — и как эти методы соотносятся с тачем?",
        font_size=16, bold=True, color=C_TEXT,
    )
    modes = [
        ("Тач (touch)", "Контрольное условие: свайп-радар и кнопки команд «Поймать», «Изгнать», «Отмена»."),
        ("Пороги IMU (threshold)", "Быстрые правила по пикам акселерометра и гироскопа: минимум CPU и задержки."),
        ("DTW по IMU (dtw)", "Сравнение с эталонами (полоса Сакое–Чиба): режимы personal (калибровка) и loso."),
        ("Камера (camera)", "MediaPipe Hand Landmarker: жесты рукой в кадре, изоляция от тряски телефона."),
    ]
    for idx, (m_title, m_desc) in enumerate(modes):
        col = idx % 2
        row = idx // 2
        left = Inches(0.55 + col * 6.25)
        top = Inches(2.9 + row * 1.95)
        _add_card(s2, left, top, Inches(5.98), Inches(1.72))
        _add_textbox(s2, left + Inches(0.2), top + Inches(0.18), Inches(5.55), Inches(0.42), m_title, font_size=17, bold=True, color=C_TERTIARY)
        _add_textbox(s2, left + Inches(0.2), top + Inches(0.65), Inches(5.55), Inches(0.92), m_desc, font_size=13, color=C_TEXT)

    # --- Slide 3: Hypotheses H1-H5 ---
    s3 = prs.slides.add_slide(blank)
    _add_header_and_footer(s3, "Гипотезы исследования (H1–H5)", "Пять проверяемых утверждений: четыре на офлайн-бенчмарке и одно на пользовательском тесте", effective_label, 3, total_slides, is_synthetic)
    hyps_spec = [
        ("H1", "Простой жест (рывок — CATCH)", "Пороги не хуже DTW по F1 и быстрее по задержке распознавания."),
        ("H2", "Траекторный жест (круг — BANISH)", "DTW даёт F1 выше порогов, особенно при изменении скорости (slow / normal / fast)."),
        ("H3", "Калибровка DTW", "Персональные эталоны (personal) дают DTW более высокую точность, чем общие (LOSO)."),
        ("H4", "Камера vs IMU", "Камера даёт меньше FP/мин на нулевом потоке, но ниже recall и выше задержку."),
        ("H5", "Обучение пользователей", "Тач быстрее и точнее для новичков, но разрыв сокращается ко второй половине блока."),
    ]
    for idx, (hid, htitle, hdesc) in enumerate(hyps_spec):
        top = Inches(1.25 + idx * 1.1)
        _add_card(s3, Inches(0.55), top, Inches(12.23), Inches(0.95))
        _add_textbox(s3, Inches(0.75), top + Inches(0.18), Inches(0.85), Inches(0.55), hid, font_size=22, bold=True, color=C_PRIMARY)
        _add_textbox(s3, Inches(1.7), top + Inches(0.12), Inches(10.8), Inches(0.35), htitle, font_size=15, bold=True, color=C_TERTIARY)
        _add_textbox(s3, Inches(1.7), top + Inches(0.47), Inches(10.8), Inches(0.4), hdesc, font_size=13, color=C_TEXT)

    # --- Slide 4: Architecture ---
    s4 = prs.slides.add_slide(blank)
    _add_header_and_footer(s4, "Архитектура и единый конвейер", "Чистое Kotlin/JVM-ядро без Android-зависимостей гарантирует идентичность бенчмарка и телефона", effective_label, 4, total_slides, is_synthetic)
    blocks_arch = [
        (":core (Kotlin/JVM)", ["Интерфейс GestureRecognizer", "4 реализации (touch, threshold, dtw, camera)", "CommandArbiter (CANDIDATE→CONFIRMED, отмена ≤2с, блок 400мс)", "Детерминированный GameEngine по tNanos и сиду"]),
        (":app (Android + M3E)", ["Compose + Material 3 Expressive", "Сенсоры IMU (50–100 Гц) + CameraX/MediaPipe", "Экраны: Игра, Тренировка, Калибровка, Эксперимент, Запись", "Экспорт сессий в CSV/JSONL без PII"]),
        (":bench + analysis/", ["Потоковый прогон записей на JVM", "Сплиты DTW personal (5 эталонов) и LOSO", "metrics.csv, speed_f1.csv, confusion_matrix.csv", "Python: offline_bench.py, user_study.py, build_defense_deck.py"]),
    ]
    for idx, (btitle, bullets) in enumerate(blocks_arch):
        left = Inches(0.55 + idx * 4.18)
        _add_card(s4, left, Inches(1.3), Inches(3.88), Inches(5.3))
        _add_textbox(s4, left + Inches(0.2), Inches(1.5), Inches(3.5), Inches(0.45), btitle, font_size=17, bold=True, color=C_PRIMARY)
        _add_bullets(s4, left + Inches(0.2), Inches(2.1), Inches(3.5), Inches(4.2), bullets, font_size=13)

    # --- Slide 5: Methodology ---
    s5 = prs.slides.add_slide(blank)
    _add_header_and_footer(s5, "Методика эксперимента", "Две независимые части: воспроизводимый офлайн-бенчмарк и внутрисубъектный тест на людях", effective_label, 5, total_slides, is_synthetic)
    _add_card(s5, Inches(0.55), Inches(1.3), Inches(5.95), Inches(5.3))
    _add_textbox(s5, Inches(0.8), Inches(1.5), Inches(5.45), Inches(0.45), "Часть 1. Офлайн-бенчмарк (:bench)", font_size=18, bold=True, color=C_TERTIARY)
    _add_bullets(s5, Inches(0.8), Inches(2.05), Inches(5.45), Inches(4.3), [
        "Датасет: ≥8 человек × 3 жеста × 3 скорости × 10 повторов.",
        "Нулевой поток ≥5 мин/чел (ходьба, стол, карман, печать).",
        "Синхронная запись IMU и MediaPipe Hand Landmarker.",
        "Потоковая сегментация без ручной нарезки окон.",
        "Метрики: F1 по классам/скоростям, FP/мин, задержка, CPU мкс/кадр.",
    ], font_size=14)

    _add_card(s5, Inches(6.83), Inches(1.3), Inches(5.95), Inches(5.3))
    _add_textbox(s5, Inches(7.08), Inches(1.5), Inches(5.45), Inches(0.45), "Часть 2. Пользовательский тест (n = 12)", font_size=18, bold=True, color=C_PRIMARY)
    _add_bullets(s5, Inches(7.08), Inches(2.05), Inches(5.45), Inches(4.3), [
        "Внутрисубъектный план, анонимные коды P01–P12.",
        "Сбалансированный латинский квадрат Уильямса (4×4 × 3).",
        "4 эквивалентных сида привязаны к позиции, не к условию.",
        "1 мин тренировки + 3 мин раунда + raw NASA-TLX и шкалы 1–7.",
        "Статистика: Фридман (W Кендалла), Уилкоксон с поправкой Холма.",
    ], font_size=14)

    # --- Slide 6: Offline Summary Table ---
    s6 = prs.slides.add_slide(blank)
    _add_header_and_footer(s6, "Офлайн-бенчмарк: сводка распознавателей", "Сравнение точности, ложных срабатываний, задержки и нагрузки CPU", effective_label, 6, total_slides, is_synthetic)
    primary = (offline or {}).get("primary_runs", [])
    headers6 = ["Распознаватель", "Macro F1", "CATCH F1", "BANISH F1", "CANCEL F1", "FP/мин", "Задержка (мс)", "CPU (мкс)"]
    rows6 = []
    for run in primary:
        pc = run["per_class"]
        rows6.append([
            run["display_label"],
            f"{run['macro']['f1']:.3f}",
            _fmt_num(pc.get("CATCH", {}).get("f1"), ".3f"),
            _fmt_num(pc.get("BANISH", {}).get("f1"), ".3f"),
            _fmt_num(pc.get("CANCEL", {}).get("f1"), ".3f"),
            f"{run['fp_per_min']:.2f}",
            f"{run['latency_median_ms']:.1f}",
            f"{run['cpu_mean_us']:.1f}",
        ])
    if not rows6:
        rows6 = [["Нет данных", "—", "—", "—", "—", "—", "—", "—"]]
    tbl_shape6 = s6.shapes.add_table(len(rows6) + 1, len(headers6), Inches(0.55), Inches(1.4), Inches(12.23), Inches(0.55 * (len(rows6) + 1)))
    _style_table(tbl_shape6.table, headers6, rows6, font_size=12)

    # --- Slide 7: F1 by Gesture & Speed (H1, H2) ---
    s7 = prs.slides.add_slide(blank)
    _add_header_and_footer(s7, "Офлайн-бенчмарк: F1 по жестам и скорости (H1, H2)", "Пороги конкурентны на рывке (CATCH), DTW выигрывает на круге (BANISH) и вариации скорости", effective_label, 7, total_slides, is_synthetic)
    _add_plot_or_placeholder(s7, plots_dir, "f1_by_gesture.png", Inches(0.55), Inches(1.3), Inches(6.0), Inches(3.8))
    _add_plot_or_placeholder(s7, plots_dir, "f1_by_speed.png", Inches(6.78), Inches(1.3), Inches(6.0), Inches(3.8))
    hyps = (offline or {}).get("hypotheses", {})
    h1 = hyps.get("h1_catch_threshold_vs_dtw")
    h2 = hyps.get("h2_banish_dtw_vs_threshold")
    note7 = (
        f"H1 (CATCH): threshold {_fmt_num(h1['threshold_catch_f1'] if h1 else None, '.3f')} vs "
        f"DTW {_fmt_num(h1['dtw_catch_f1'] if h1 else None, '.3f')} | "
        f"H2 (BANISH): DTW {_fmt_num(h2['dtw_banish_f1'] if h2 else None, '.3f')} vs "
        f"threshold {_fmt_num(h2['threshold_banish_f1'] if h2 else None, '.3f')}."
    )
    _add_card(s7, Inches(0.55), Inches(5.35), Inches(12.23), Inches(1.35))
    _add_textbox(s7, Inches(0.8), Inches(5.55), Inches(11.7), Inches(0.95), note7, font_size=15, color=C_TEXT)

    # --- Slide 8: DTW Personal vs LOSO (H3) & Parametric Sweep ---
    s8 = prs.slides.add_slide(blank)
    _add_header_and_footer(s8, "DTW: персональные эталоны vs LOSO (H3) и параметры", "Влияние персональной калибровки и чувствительность к гиперпараметрам", effective_label, 8, total_slides, is_synthetic)
    _add_plot_or_placeholder(s8, plots_dir, "dtw_personal_vs_loso.png", Inches(0.55), Inches(1.3), Inches(6.0), Inches(3.8))
    _add_plot_or_placeholder(s8, plots_dir, "param_sweep.png", Inches(6.78), Inches(1.3), Inches(6.0), Inches(3.8))
    h3 = hyps.get("h3_dtw_personal_vs_loso")
    note8 = (
        f"H3: DTW Personal Macro F1 = {h3['personal_macro_f1']:.3f}, "
        f"DTW LOSO Macro F1 = {h3['loso_macro_f1']:.3f} (прирост от калибровки: {h3['delta_macro_f1']:+.3f})."
        if h3 else "H3: данные для сравнения DTW Personal и LOSO не переданы."
    )
    _add_card(s8, Inches(0.55), Inches(5.35), Inches(12.23), Inches(1.35))
    _add_textbox(s8, Inches(0.8), Inches(5.55), Inches(11.7), Inches(0.95), note8, font_size=15, color=C_TEXT)

    # --- Slide 9: FP/min & Latency (H4) ---
    s9 = prs.slides.add_slide(blank)
    _add_header_and_footer(s9, "Ложные срабатывания и задержка (H4)", "Компромисс между защитой от ложных срабатываний на нулевом потоке, полнотой и задержкой", effective_label, 9, total_slides, is_synthetic)
    _add_plot_or_placeholder(s9, plots_dir, "fp_and_latency.png", Inches(0.55), Inches(1.3), Inches(8.2), Inches(4.5))
    _add_card(s9, Inches(8.95), Inches(1.3), Inches(3.83), Inches(4.5))
    _add_textbox(s9, Inches(9.15), Inches(1.5), Inches(3.45), Inches(0.42), "Ключевые числа H4", font_size=16, bold=True, color=C_TERTIARY)
    h4 = hyps.get("h4_camera_vs_imu")
    h4_bullets = [
        f"Камера FP/мин: {_fmt_num(h4['camera_fp_per_min'] if h4 else None)}",
        f"Пороги FP/мин: {_fmt_num(h4.get('threshold_fp_per_min') if h4 else None)}",
        f"Камера Recall: {_fmt_num(h4['camera_macro_recall'] if h4 else None, '.3f')}",
        f"Камера задержка: {_fmt_num(h4['camera_latency_median_ms'] if h4 else None, '.0f', ' мс')}",
        f"Пороги задержка: {_fmt_num(h4.get('threshold_latency_median_ms') if h4 else None, '.0f', ' мс')}",
    ]
    _add_bullets(s9, Inches(9.15), Inches(2.05), Inches(3.45), Inches(3.5), h4_bullets, font_size=13)

    # --- Slide 10: User Study & Learning Curve (H5) ---
    s10 = prs.slides.add_slide(blank)
    _add_header_and_footer(s10, "Пользовательский тест и обучение (H5)", "Непараметрическое сравнение 4 условий (Фридман, W Кендалла) и динамика разрыва с тачем", effective_label, 10, total_slides, is_synthetic)
    by_cond = (study or {}).get("by_condition", {})
    headers10 = ["Метрика", "n", "χ²", "p", "W"]
    rows10 = []
    for key, title in [("time_ms", "Время (мс)"), ("success_rate", "Успех"), ("raw_tlx", "NASA-TLX"), ("convenience", "Удобство"), ("fatigue", "Усталость")]:
        item = by_cond.get(key)
        fr = (item or {}).get("friedman") or {}
        rows10.append([
            title,
            str((item or {}).get("n", "—")),
            _fmt_num(fr.get("statistic")),
            _fmt_p(fr.get("p")),
            _fmt_num(fr.get("kendall_w")),
        ])
    tbl10 = s10.shapes.add_table(len(rows10) + 1, len(headers10), Inches(0.55), Inches(1.3), Inches(5.7), Inches(3.1))
    _style_table(tbl10.table, headers10, rows10, font_size=11)

    h5_items = ((study or {}).get("learning") or {}).get("h5", [])
    h5_lines = [
        f"{row['condition']}: Δразрыв={_fmt_num(row.get('median_time_gap_shrink_ms'), '+.0f', ' мс')} (p_holm={_fmt_p((row.get('time_test') or {}).get('p_holm'))})"
        for row in h5_items
    ] or ["Нет данных H5"]
    _add_card(s10, Inches(0.55), Inches(4.65), Inches(5.7), Inches(2.15))
    _add_textbox(s10, Inches(0.75), Inches(4.8), Inches(5.3), Inches(0.38), "Сокращение разрыва с тачем (H5)", font_size=14, bold=True, color=C_TERTIARY)
    _add_bullets(s10, Inches(0.75), Inches(5.2), Inches(5.3), Inches(1.5), h5_lines, font_size=12)

    _add_plot_or_placeholder(s10, plots_dir, "learning.png", Inches(6.5), Inches(1.3), Inches(6.28), Inches(5.5))

    # --- Slide 11: Hypotheses Verdict & Conclusions ---
    s11 = prs.slides.add_slide(blank)
    _add_header_and_footer(s11, "Проверка гипотез и выводы", "Итоговый ответ на исследовательский вопрос и ограничения эксперимента", effective_label, 11, total_slides, is_synthetic)
    v_rows = _evaluate_hypotheses_rows(offline, study)
    tbl11 = s11.shapes.add_table(len(v_rows) + 1, 4, Inches(0.55), Inches(1.25), Inches(12.23), Inches(3.3))
    _style_table(tbl11.table, ["Гипотеза", "Формулировка", "Результат", "Статус"], v_rows, font_size=11)

    _add_card(s11, Inches(0.55), Inches(4.8), Inches(12.23), Inches(2.0), fill_color=C_ERROR_BG if is_synthetic else C_CARD, border_color=C_ERROR if is_synthetic else C_PRIMARY)
    concl_title = "Ограничение: ТЕСТОВЫЙ ПРОГОН НА СИНТЕТИЧЕСКИХ ФИКСТУРАХ" if is_synthetic else "Выводы и ограничения"
    concl_bullets = (
        [
            "Презентация собрана на синтетических фикстурах для проверки конвейера (DATA SOURCE: SYNTHETIC TEST FIXTURES).",
            "Перед защитой замените входные JSON/PNG результатами реального прогона :bench и пользовательского теста P01–P12.",
        ]
        if is_synthetic
        else [
            "Усложнение алгоритма (DTW) окупается на траекторных жестах и при вариации скорости, особенно с персональной калибровкой.",
            "Пороги остаются оптимальными по задержке и CPU для простых импульсных жестов; камера минимизирует FP ценой задержки.",
            "Ограничения: выборка n = 12, одна модель смартфона, фиксированное освещение, энергопотребление вне скоупа.",
        ]
    )
    _add_textbox(s11, Inches(0.8), Inches(4.95), Inches(11.7), Inches(0.38), concl_title, font_size=15, bold=True, color=C_ERROR if is_synthetic else C_TERTIARY)
    _add_bullets(s11, Inches(0.8), Inches(5.38), Inches(11.7), Inches(1.3), concl_bullets, font_size=13)

    out_pptx.parent.mkdir(parents=True, exist_ok=True)
    prs.save(str(out_pptx))

    if out_report is not None:
        _render_report_markdown(
            template_path,
            out_report,
            offline,
            study,
            synthetic=is_synthetic,
            label=effective_label,
        )

    return out_pptx


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline-json", type=Path, help="JSON summary produced by analysis/offline_bench.py")
    parser.add_argument("--study-json", type=Path, help="JSON report produced by analysis/user_study.py")
    parser.add_argument("--plots-dir", type=Path, help="Directory with PNG plots from offline_bench.py and user_study.py")
    parser.add_argument("--out-pptx", type=Path, required=True, help="Output .pptx file path")
    parser.add_argument("--out-report", type=Path, help="Optional output path for rendered Markdown report")
    parser.add_argument("--template", type=Path, default=DEFAULT_TEMPLATE, help="Markdown report template path")
    parser.add_argument("--label", default=DEFAULT_LABEL, help="Data source label shown in deck and report")
    parser.add_argument(
        "--synthetic-demo",
        action="store_true",
        help="Force synthetic test-fixture warning label and banners",
    )
    args = parser.parse_args()

    build_deck_and_report(
        offline_json=args.offline_json,
        study_json=args.study_json,
        plots_dir=args.plots_dir,
        out_pptx=args.out_pptx,
        out_report=args.out_report,
        template_path=args.template,
        label=args.label,
        synthetic_demo=args.synthetic_demo,
    )


if __name__ == "__main__":
    main()
