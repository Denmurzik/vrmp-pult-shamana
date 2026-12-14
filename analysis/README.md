# Анализ пользовательского теста

Скрипт проверяет различия между четырьмя условиями управления и изменение разрыва
между тачем и жестами. План эксперимента и определения метрик приведены в
[RESEARCH.md](../docs/RESEARCH.md#часть-2-пользовательский-тест).

## Запуск

Из корня репозитория с Python 3.12.

```bash
python -m pip install -r analysis/requirements.txt
python -m unittest discover -s analysis -v
MPLBACKEND=Agg python analysis/user_study.py /path/to/blocks.json --plot /path/to/learning.png > /path/to/report.json
```

Вход — подготовленные из логов и анкет наблюдения. Это промежуточный файл для
анализа, формат сырого экспорта приложения описан в
[ARCHITECTURE.md](../docs/ARCHITECTURE.md#формат-записей). Держите вход и отчёт вне git.

```json
{
  "blocks": [{
    "participant_id": "P01",
    "condition": "touch",
    "position": 1,
    "completed": true,
    "successes": 2,
    "errors": 1,
    "misses": 1,
    "cancelled": 0,
    "false_positives": 0,
    "gesture_latency_ms": 40,
    "trials": [{"success_ms": 900}, {"success_ms": null}, {"success_ms": 650}],
    "tlx": [30, 20, 35, 20, 35, 10],
    "convenience": 6,
    "control": 5,
    "fatigue": 2
  }]
}
```

Обязательны код участника P01–P12, условие (`touch`, `threshold`, `dtw`, `camera`)
и позиция 1–4. Одна строка соответствует одному участнику в одном условии. Для
прерванного блока укажите `completed: false`. Если блок повторили, укажите выбранную
для анализа запись в соответствии с протоколом и сохраните историю в исходных логах.

- `trials` перечисляет завершённые исходы духов в порядке появления. Время указывается
  в миллисекундах от появления до успешного действия. Для пропуска укажите `null`.
  Успех, откаченный отменой, учитывайте по окончательному исходу духа.
- `successes` — число обработанных духов, `misses` — число пропущенных. Если передан
  `trials`, доля успехов и медиана времени рассчитываются по нему. Без `trials`
  доля рассчитывается из `successes` и `misses`, время остаётся пустым.
- `errors`, `cancelled` и `false_positives` — счётчики по определениям плана исследования.
  `gesture_latency_ms` — медиана задержки по блоку, если она доступна.
- `tlx` содержит шесть оценок 0–100 в порядке анкеты. Вопрос о результативности
  кодируется от хорошей работы (0) к плохой (100). Итог — среднее всех шести
  оценок. `convenience`, `control` и `fatigue` — ответы по шкале 1–7.
- Опциональные метрики можно опустить или указать `null`. Отсутствие измерения
  сохраняется как пропуск. Для истинного отсутствия ошибок или отмен укажите 0.

### Импорт ZIP из приложения

Скрипт собирает итоговые счётчики блока из файлов `events.jsonl` внутри ZIP
эксперимента. Если итог блока не записан, завершено меньше трёх раундов или
границы показывают, что измеряемый раунд закончился до 60 секунд, в результат
попадёт `completed: false`. При повторах передайте только выбранную
для анализа запись по каждой позиции и условию. Скрипт отклоняет дубликаты.

```bash
python analysis/import_study_export.py /path/to/experiment/*.zip > /path/to/blocks.json
```

Скрипт также восстанавливает исходы духов в порядке появления, если события
измеряемых раундов согласуются с итоговыми счётчиками. Тренировка исключается.
Если успешное действие отменено или событий недостаточно для проверки, скрипт
сохраняет итоговые счётчики блока без `trials`. Для последовательно записанных
границ измеряемого раунда импорт считает медиану задержки распознавателя
(`t_emit_ns − t_end_ns`) по обнаруженным жестам внутри раунда. Эта метрика
измеряется в шкале входных кадров и не включает время до отображения отклика.
Подтверждённые вручную исходы можно добавить по схеме выше.

Чтобы присоединить ответы и проверенное число ложных срабатываний при импорте,
передайте `--questionnaires /path/to/answers.json`. Файл содержит JSON-массив,
например:

```json
[
  {
    "participant_id": "P01",
    "position": 1,
    "condition": "touch",
    "tlx": [30, 20, 35, 20, 35, 10],
    "convenience": 6,
    "control": 5,
    "fatigue": 2,
    "false_positives": 0
  }
]
```

Ответы сопоставляются по коду, позиции и условию. Скрипт отклоняет повторные
анкеты и строки без соответствующего экспорта. Ответы и счётчик можно пропускать.
Имена и свободный текст в этот файл не входят.

## Отчёт

Если вход помечен как синтетическая фикстура, JSON-отчёт сохраняет поле
`"synthetic_fixture": true`. Генератор презентации и отчёта защиты использует
эту метку, даже если на входе есть только результаты пользовательского теста.

- `by_condition` и `by_position` — отдельные сравнения по метрикам. Для каждой
  метрики берутся участники с полным набором наблюдений. Приведены Фридман
  с W Кендалла и парные тесты Уилкоксона с поправкой Холма по шести парам.
  Знак рангово-бисериальной корреляции соответствует разности «левое − правое».
  P-значение Фридмана использует приближение хи-квадрат, его точность ограничена
  при четырёх условиях. Для Уилкоксона перебираются смены знаков при n ≤ 12.
- `learning.curves` — медиана времени среди успешных действий и доля успехов по
  порядковому номеру духа. Для каждой точки приводится число участников.
- `learning.h5` — парное сравнение разницы между тачем и каждым жестовым
  условием в двух половинах блока. Положительный `*_gap_shrink` означает
  уменьшение преимущества тача. Для времени учитываются участники с успешным
  действием в обеих половинах обоих условий. Для доли успехов остаются и
  нулевые половины. Холм применяется к доступным тестам H5 по обеим метрикам.
- `impressions` — исследовательские корреляции Спирмена между впечатлениями и
  объективными метриками внутри каждого условия. Сопоставление с интервью
  делается по анонимному коду отдельно.

Документация статистических методов. [Фридман](https://docs.scipy.org/doc/scipy/reference/generated/scipy.stats.friedmanchisquare.html),
[Уилкоксон](https://docs.scipy.org/doc/scipy/reference/generated/scipy.stats.wilcoxon.html),
[Спирмен](https://docs.scipy.org/doc/scipy/reference/generated/scipy.stats.spearmanr.html).

---

## Офлайн-бенчмарк (`offline_bench.py`)

Агрегирует выходы `:bench` (`metrics.csv`, `confusion_matrix.csv`, `speed_f1.csv`, опционально `run_meta.json`), строит сравнения по гипотезам H1–H4, кривые параметрических прогонов и 5 PNG-графиков (`f1_by_gesture.png`, `f1_by_speed.png`, `fp_and_latency.png`, `dtw_personal_vs_loso.png`, `param_sweep.png`).

```bash
MPLBACKEND=Agg python analysis/offline_bench.py build/bench-runs \
  --out-json build/analysis/offline.json \
  --plots-dir build/analysis/plots
```

## Сборка презентации и отчёта (`build_defense_deck.py`)

Собирает широкоформатную презентацию 16:9 (`.pptx`, 11 слайдов в тёмной палитре `DESIGN_SYSTEM.md`) и при указании `--out-report` заполняет шаблон [docs/report/REPORT.md](../docs/report/REPORT.md) реальными таблицами и выводами.

```bash
python analysis/build_defense_deck.py \
  --offline-json build/analysis/offline.json \
  --study-json build/analysis/study.json \
  --plots-dir build/analysis/plots \
  --out-pptx build/analysis/defense_deck.pptx \
  --out-report build/analysis/REPORT_filled.md
```

## Синтетические тестовые фикстуры (`generate_test_fixtures.py`)

Для сквозной проверки конвейера без реальных записей участников используется детерминированный генератор **явно помеченных синтетических фикстур** (`"synthetic_fixture": true`). Фикстуры пишутся только в `--out` (например, `build/analysis-smoke/` — вне git) и **никогда** не выдаются за реальные данные: `offline_bench.py` и `build_defense_deck.py` автоматически выставляют баннер `DATA SOURCE: SYNTHETIC TEST FIXTURES`.

```bash
python analysis/generate_test_fixtures.py --seed 42 --out build/analysis-smoke/fixtures
MPLBACKEND=Agg python analysis/offline_bench.py build/analysis-smoke/fixtures/bench \
  --out-json build/analysis-smoke/offline.json \
  --plots-dir build/analysis-smoke/plots
MPLBACKEND=Agg python analysis/user_study.py build/analysis-smoke/fixtures/study/blocks.json \
  --plot build/analysis-smoke/plots/learning.png > build/analysis-smoke/study.json
python analysis/build_defense_deck.py --synthetic-demo \
  --offline-json build/analysis-smoke/offline.json \
  --study-json build/analysis-smoke/study.json \
  --plots-dir build/analysis-smoke/plots \
  --out-pptx build/analysis-smoke/defense_deck.pptx \
  --out-report build/analysis-smoke/REPORT_demo.md
```
