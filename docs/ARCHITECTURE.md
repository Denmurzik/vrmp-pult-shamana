# Архитектура

Детальное техническое задание (сценарии использования, макеты экранов, проектная модель БД и права доступа) — в [docs/stage2-3/TZ.md](stage2-3/TZ.md).

## Модули

```
vrmp/
├── core/        Чистый Kotlin (JVM), без Android. Обработка сигналов, распознаватели,
│                CommandArbiter, игровая логика (правила, духи, сиды), форматы записей.
├── app/         Android-приложение: Compose UI, датчики, CameraX + MediaPipe,
│                вибрация/звук, запись сессий, режимы игры/эксперимента/датасета.
├── bench/       JVM CLI: прогоняет распознаватели из :core по записям, пишет метрики в CSV.
├── analysis/    Python: статистика, графики, ноутбуки.
├── data/        Записи (в .gitignore, кроме маленьких сэмплов в data/samples/).
└── docs/        Спецификация, исследование, архитектура, план, решения.
```

Главное правило: **всё, что влияет на результат распознавания, живёт в `:core`.**
Тогда офлайн-бенчмарк проверяет ровно тот код, что работает на телефоне.

## Поток данных

```
Android sensors ─┐
CameraX→MediaPipe┼─► InputFrame ─► GestureRecognizer ─► RecognizerEvent ─► CommandArbiter ─► GameCommand ─► GameEngine
Touch UI ────────┘        │                                                       │
                          └──────────────► SessionRecorder ◄──────────────────────┘
```

## Ключевые интерфейсы (`:core`)

```kotlin
sealed interface InputFrame { val tNanos: Long }
data class ImuFrame(
    override val tNanos: Long,
    val linAcc: Vec3,      // m/s², без гравитации, система координат устройства
    val gyro: Vec3,        // rad/s
    val rotation: Quat,    // GAME_ROTATION_VECTOR
) : InputFrame
data class HandFrame(
    override val tNanos: Long,
    val present: Boolean,
    val landmarks: List<Vec3>, // 21 точка MediaPipe, нормированные координаты
) : InputFrame
data class TouchFrame(override val tNanos: Long, val action: TouchAction) : InputFrame

enum class Gesture { CATCH, BANISH, CANCEL }

sealed interface RecognizerEvent {
    data class Candidate(val gesture: Gesture, val tNanos: Long) : RecognizerEvent
    data class Detected(
        val gesture: Gesture, val confidence: Double,
        val tStart: Long, val tEnd: Long, val tEmit: Long,
    ) : RecognizerEvent
    data class Rejected(val tNanos: Long, val reason: String) : RecognizerEvent
}

interface GestureRecognizer {
    val id: String                  // "threshold", "dtw", "camera", "touch"
    fun reset()
    fun onFrame(frame: InputFrame): List<RecognizerEvent>
}
```

- Распознаватели **детерминированы**: одинаковый поток кадров → одинаковые события.
  Никаких `System.currentTimeMillis()` внутри — только `tNanos` из кадров.
- Скан (ориентация → азимут) — `HeadingTracker` (`core/.../orientation/HeadingTracker.kt`), общий для всех IMU/камерных условий:
  переводит кватернион устройство→мир (`GAME_ROTATION_VECTOR`) в относительный азимут в `[-π, π)` (положительный — по часовой стрелке),
  поддерживает калибровку нуля (`calibrateZero`, совместим с `CalibrationProfile.zeroHeadingRotation`) и устойчив к наклону телефона
  (проекция `+Y` на горизонтальную плоскость с плавным переходом на `∓Z` вблизи вертикали).
- `CommandArbiter` (`core/.../arbiter/CommandArbiter.kt`) реализует детерминированный конечный автомат
  состояний из [SPEC.md](SPEC.md#3-жизненный-цикл-команды) (`IDLE → CANDIDATE → CONFIRMED → COMMITTED / CANCELLED / REJECTED`):
  окно отмены 2 с, рефрактерный период 400 мс (не блокирует `Gesture.CANCEL`), авто-коммит предыдущей команды при новой подтверждённой команде.
- `GameEngine` (`core/.../game/GameEngine.kt`, `GameModels.kt`) — детерминированная логика раунда:
  спавн духов по фиксированному сиду (`SpiritSpawner`), видимость только в конусе сканера
  (±15°, при тумане ±7.5°), проверка команд и откат по `commandId`, жизни/мана/ловушки/атаки
  и их отключение в `experimentMode`.
- Навигация, главное меню и настройки (`app/.../MainActivity.kt`, `settings/AppSettings.kt`,
  `ui/menu/MenuScreen.kt`, `ui/settings/SettingsScreen.kt`, `ui/components/ScreenHeader.kt`):
  стартовый экран — `MenuScreen` (Material 3 Expressive, `ShamanTheme`) с переходом в игру, тренировку,
  эксперимент, запись датасета, калибровку и настройки; системная кнопка «Назад» (`BackHandler`) и общий
  верхний заголовок `ScreenHeader` на всех дочерних экранах. Профиль распознавателя (`AppSettings`:
  активный режим ввода, порог рывка, угол круга изгнания, порог DTW, флаг отладочного оверлея) хранится
  в `filesDir/app_settings.properties` через `FileSettingsStore`, а фабрика `createRecognizer()` строит
  `TouchRecognizer`, `ThresholdRecognizer`, `DtwRecognizer` (с эталонами `DtwTemplate.fromCalibration`)
  или `CameraRecognizer`.
- Экран игры и 4 способа ввода (`app/.../ui/game/GameScreen.kt`, `RadarArcCanvas.kt`, `game/GameController.kt`,
  `game/TouchCommandArbiter.kt`, `ui/theme/Theme.kt`): тема Material 3 Expressive (`ShamanTheme`),
  радар-дуга с отображением только духов в конусе; в режиме `TOUCH` — поворот свайпом и кнопки «Поймать» /
  «Изгнать» / «Отмена»; в `THRESHOLD` / `DTW` — поток `AndroidImuStream` → `HeadingTracker` (с калибровкой нуля)
  и активный распознаватель → `TouchCommandArbiter` (`CommandArbiter`) → `GameEngine`; в `CAMERA` — одновременно
  `AndroidImuStream` (для сканирования азимута) и `HandCamera` (`HandFrame` → `CameraRecognizer`).
  При включённом `debugOverlayEnabled` выводится компактный оверлей телеметрии IMU/руки и фазы арбитра.
- Дополнительный ввод игры (`app/.../sensors/AndroidGameSensors.kt`, `AndroidFogMicrophone.kt`):
  `TYPE_PROXIMITY` обновляет укрытие, `ACTION_POWER_CONNECTED` активирует алтарь между раундами,
  `MainActivity` передаёт нажатия громкости в `GameController` во время активного раунда.
  Подписки действуют на экране игры при активном приложении. При тумане и наличии `RECORD_AUDIO`
  `AudioRecord` передаёт моно PCM 16 кГц в `FogBreathDetector` из `:core`. Уровень RMS измеряется
  в скользящем окне 20 мс с шагом в один отсчёт. Туман рассеивается, когда окна с уровнем
  RMS ≥ 3277 единиц PCM16 (около 10 % от полного уровня) подряд покрывают 300 мс сигнала.
  Аудио обрабатывается в памяти. Экран эксперимента использует отдельный контроллер без этих подписок.
- Обратная связь (`core/.../feedback/FeedbackPlanner.kt`, `app/.../feedback/AndroidFeedbackPlayer.kt`):
  расчёт интервала, амплитуды и тона ∝ близости луча к духу, паттерны откликов `CANDIDATE` / `CONFIRMED` /
  `CANCELLED` / `ERROR` / `ATTACK`, воспроизведение через `Vibrator` и синтез тонов в `AudioTrack`.
- Тренажёр жестов (`core/.../training/GestureTrainer.kt`, `app/.../training/TrainingController.kt`,
  `app/.../ui/training/TrainingScreen.kt`): 3 успешных повтора на каждый жест с подсказками и подсчётом попыток;
  подключает выбранный в `AppSettings` распознаватель и потоки `AndroidImuStream` / `HandCamera` (с сохранением тач-кнопок).
- Режим эксперимента (`core/.../experiment/ExperimentProtocol.kt`, `app/.../experiment/ExperimentController.kt`,
  `app/.../ui/experiment/ExperimentScreen.kt`): сбалансированный латинский квадрат Уильямса 4×4,
  1 мин тренировка (сид `1001`, флаг `is_training` в логе) + 3×60 с измеряемых раундов по [сидам позиции](PROTOCOL.md#порядок-условий-и-сиды),
  автоматическое переключение распознавателя и потоков (`TOUCH` / `THRESHOLD` / `DTW` / `CAMERA`) под `block.condition`,
  запись каждого блока через `SessionRecorder` (`meta.json`, `imu.csv`, `hand.csv`, `events.jsonl` через `asExperimentLogSink()`),
  агрегация `BlockResult` после 3-го раунда, отключение доп. событий и кнопка «Экспортировать» ZIP на экране итогов.
- Запись и экспорт сессий (`core/.../recording/SessionRecorder.kt`, `SessionModels.kt`, `SessionJson.kt`,
  `SessionArchive.kt`, `app/.../recording/AndroidSessionStorage.kt`, `SessionShareHelper.kt`):
  буферизованная запись `meta.json`, `imu.csv`, `hand.csv`, `labels.csv` и `events.jsonl` в `:core` без Android-зависимостей,
  упаковка в ZIP с сохранением пути `data/<kind>/<session_id>/...`, экспорт через Android Share Sheet (`FileProvider`)
  или `adb exec-out run-as ru.nsu.vrmp.shaman tar -cf - -C files/sessions data > sessions.tar`.
- Режим записи датасета (`core/.../dataset/DatasetCaptureSession.kt`, `app/.../dataset/DatasetController.kt`,
  `app/.../ui/dataset/DatasetScreen.kt`): детерминированный автомат по монотонному `tNanos` для
  серий жестов (3 жеста × 3 скорости, отсчёт 3 с, окно записи 2.5 с, подтверждение или повтор)
  и нулевых записей (`walk`, `table`, `pocket`, `typing`, по умолчанию 2 мин, `gesture="null"`),
  запись в `SessionRecorder` (`labels.csv`, `imu.csv` и опционально `hand.csv` через `HandCamera` при наличии разрешения камеры) и экспорт ZIP.
- Калибровка (`core/.../calibration/CalibrationManager.kt`, `app/.../calibration/CalibrationController.kt`,
  `FileCalibrationStore`, `ImuSampler`, `app/.../ui/calibration/CalibrationScreen.kt`): нулевое направление,
  запись по 5 эталонов каждого IMU-жеста для DTW, проверка камеры и освещения, сохранение профиля в `filesDir`.
- Поток датчиков IMU и диагностика (`app/.../sensors/`: `AndroidImuStream`, `ImuFrameSynchronizer`,
  `SensorRateTracker`, `ImuMetricsTracker`, `ImuSignalBuffer`, `SensorsController`, `app/.../ui/sensors/SensorsScreen.kt`):
  подписка на `TYPE_LINEAR_ACCELERATION`, `TYPE_GYROSCOPE` и `TYPE_GAME_ROTATION_VECTOR` (`SENSOR_DELAY_GAME` или
  `SENSOR_DELAY_FASTEST`) на выделенном `HandlerThread`, синхронизация разнородных событий по `SensorEvent.timestamp`
  в `ImuFrame` (линейная интерполяция гироскопа и shortest-path SLERP кватерниона ориентации с защитой от рассинхрона),
  расчёт фактической частоты по скользящему окну меток времени и экран «Датчики» с живыми графиками.
  Для `SENSOR_DELAY_FASTEST` на Android 12 и новее в манифесте объявлено разрешение `HIGH_SAMPLING_RATE_SENSORS`.
  `ImuSampler` доставляет синхронизированные кадры на главный поток. Для калибровки нуля
  он читает последний принятый отсчёт `GAME_ROTATION_VECTOR` по метке времени датчика.

## Распознаватели

**Пороги** (`ThresholdRecognizer`, `core/.../recognition/ThresholdRecognizer.kt`):
детерминированный IMU-распознаватель (`id = "threshold"`) с конфигурируемым `ThresholdRecognizer.Config`
(для подбора параметров в `:bench`): EMA-сглаживание `linAcc` и `gyro` (`emaAlpha = 0.35`),
игнорирование не-IMU кадров и нефинитных значений.
- `CATCH` (рывок вверх): пик `linAcc.y` с гистерезисом старт/стоп (`6.0 / 2.0` м/с²) и окном длительности `60–500` мс;
- `CANCEL` (встряхивание): ≥ 3 смены знака сильного ускорения (`≥ 7.0` м/с²) по любой оси за `600` мс с рефрактерным сбросом;
- `BANISH` (круг): накопленный угол `gyro.z` вокруг нормали экрана ≥ 300° (`5π/3` рад) в одном направлении (CW/CCW) за `200–1500` мс.
Выдаёт `Candidate` на раннем пороге, `Detected` с оценкой уверенности `[0, 1]` и `Rejected` при нарушении длительности, таймауте или развороте.

**DTW** (`DtwRecognizer`, `Dtw`, `DtwTemplate` в `core/.../recognition/`): сегментация по EMA-сглаженной
энергии движения (`linAcc.norm() + gyroEnergyWeight * gyro.norm()`) с гистерезисом, дебаунсом окончания
(`endHoldNanos`) и ограничениями длительности (`minDurationNanos`..`maxDurationNanos`) → извлечение
признаков (`FeatureSet`: `LIN_ACC_ONLY`, `GYRO_ONLY`, `LIN_ACC_AND_GYRO`) → равномерный ресэмплинг
(`resampleLength`, по умолчанию 32) и поканальная z-нормализация → DTW с полосой Сакое–Чиба
(`sakoeChibaBandRatio`) до каждого эталона (`DtwTemplate.fromCalibration(CalibrationProfile)`) → 1-NN,
отказ (`Rejected`) при расстоянии выше `rejectThreshold`, коротком сегменте или отсутствии эталонов.
Реализация своя, чистый Kotlin/JVM в `:core`, без внешних ML-библиотек.

**Тач** (`TouchRecognizer`): преобразует нажатия на кнопки в события арбитра. Свайп
меняет направление сканирования через отдельный трекер.

### Камерный распознаватель

`CameraRecognizer` обрабатывает `HandFrame` с 21 точкой MediaPipe. Длина от запястья до основания
среднего пальца задаёт масштаб движения. Распознаватель передаёт события через общий интерфейс
и использует время отсчётов.

- **Кулак.** Для каждого из четырёх пальцев сравниваются прямая и ломаная от основания до
  кончика. Открытая ладонь подготавливает распознавание на 700 мс. Сгибание всех четырёх пальцев
  сначала даёт кандидата, затем подтверждает поимку на более высоком пороге. Повторная
  поимка возможна после раскрытия ладони. Незавершённое сгибание отклоняется
  через 700 мс. Подтверждённый взмах или круг также снимает подготовку поимки.
- **Круг.** Алгоритм накапливает угол движения кончика указательного вокруг центроида
  траектории в плоскости кадра. Изгнание подтверждается при повороте не менее 300° и
  сближении концов траектории в окне до 1,5 с. Учитываются оба направления вращения.
- **Взмах.** Движение центра ладони преимущественно по горизонтали даёт отмену после
  двух значимых смен направления за 800 мс. Мелкие перемещения отфильтровываются
  по масштабу ладони.

При потере руки более чем на 300 мс распознаватель отклоняет активного кандидата, очищает
историю движения и ждёт свежих кадров. Пороги заданы для первой реализации, их работу на
реальных движениях проверяет офлайн-бенчмарк. [Модель точек MediaPipe](https://developers.google.com/edge/mediapipe/solutions/vision/hand_landmarker)

## Вход с фронтальной камеры

`HandCamera` привязывает CameraX ImageAnalysis к жизненному циклу Android и отправляет
кадры в MediaPipe Hand Landmarker в режиме LIVE_STREAM. Один запрос находится в обработке
одновременно. Если результат не приходит за секунду, следующий кадр заменяет ожидающий.
Запоздалый ответ не сопоставляется с новым кадром. Каждый принятый результат преобразуется в `HandFrame` с 21 точкой либо
с признаком отсутствия кисти. Наносекунды кадра сохраняются отдельно от метки MediaPipe
в миллисекундах. При Camera2 REALTIME время совпадает со шкалой `elapsedRealtimeNanos`.
Для UNKNOWN используется оценка смещения по первому кадру. Интерфейс помечает такой
поток как непригодный для синхронного сбора IMU и камеры.

Экран калибровки показывает зеркальный предпросмотр, скелет и частоту обработанных кадров
за последнюю секунду. Предпросмотр хранит отдельную копию кадра в памяти. Модель Hand Landmarker Full FP16
поставляется в APK. SHA-256 `fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1`.
[Модель и лицензия Apache-2.0](https://huggingface.co/litert-community/MediaPipe-HandLandmarker-Full)

## Формат записей

Одна сессия = одна папка `data/<kind>/<session_id>/`:

| Файл | Содержимое |
|---|---|
| `meta.json` | `schema_version` (`1`), `session_id`, `kind`, ID участника (`P01`…`P99` или `null`), условие, сид, устройство, версия приложения, git SHA, параметры распознавателей |
| `imu.csv` | `t_ns,ax,ay,az,gx,gy,gz,qw,qx,qy,qz` (десятичная точка `Locale.US`) |
| `hand.csv` | `t_ns,present,x0,y0,z0,…,x20,y20,z20` (65 колонок; при `present=false` ячейки координат пустые) |
| `labels.csv` | (датасет) `t_start_ns,t_end_ns,gesture,speed` |
| `events.jsonl` | события распознавателя, арбитра, тача, игры и эксперимента с полями `t_ns`, `source`, `type`, `payload` |

Время — `SensorEvent.timestamp` / таймстемп кадра камеры в одной шкале (`elapsedRealtimeNanos`).
Персональных данных в записях нет: только анонимный ID.
На устройстве сессии сохраняются в `filesDir/sessions/data/<kind>/<session_id>/`; экспорт — ZIP через Share Sheet (`SessionShareHelper`) или `adb` (для debug-сборок через `run-as`).

## Офлайн-бенчмарк (`:bench`)

CLI в `bench/src/main/kotlin/ru/nsu/vrmp/shaman/bench/`:
- `RecordingLoader` загружает сессии (`meta.json`, `imu.csv`, `hand.csv`, `labels.csv`), объединяет кадры IMU и камеры в хронологическом порядке (`tNanos`), трактует отсутствие меток или строки `gesture="null"` как нулевой поток.
- `StreamingEvaluator` прогоняет кадры через любой `GestureRecognizer` без подглядывания в метки, делает 1-к-1 сопоставление с настраиваемым окном допуска (`--tolerance-ms`, по умолчанию 500 мс) и считает precision / recall / F1 по классам и macro, матрицу ошибок (с классом `NONE`), FP/мин на нулевом потоке, F1 по скоростям (`slow`, `normal`, `fast`), медиану/p95 задержки (`tEmit - tEnd` и `tEmit - label.tEndNs`) и CPU-время на кадр (мкс).
- `DtwSplitPlanner` формирует разбиения без утечки данных для режимов `standard`, `personal` (первые `k=5` сегментов каждого жеста участника — эталоны, остальные — тест) и `loso` (leave-one-subject-out).
- `RecognizerRegistry` содержит все четыре распознавателя (`"touch"`, `"threshold"`, `"dtw"`, `"camera"`) с преобразованием `TemplateSegment` → `DtwTemplate` и валидацией параметров CLI (`--param key=value`).
- `CsvReportWriter` пишет `metrics.csv` (включая колонку `params`), `confusion_matrix.csv`, `speed_f1.csv` в формате `Locale.US` (точка в дробях) и `run_meta.json` с метаданными прогона и параметрами.
- Синтетические сэмплы для smoke-проверки лежат в `data/samples/demo_01/` и `data/samples/demo_null_01/`.

Пример запуска:
```bash
./gradlew :bench:run --args="--input data/samples --recognizer dtw --out build/bench-out --mode loso --tolerance-ms 500 --param bandRatio=0.2 --param rejectThreshold=1.5"
```

## Сборка и проверки

- Gradle (Kotlin DSL), version catalog `gradle/libs.versions.toml`.
- `./gradlew :core:test` — юнит-тесты ядра (JUnit 6), обязательны для распознавателей и арбитра.
- `./gradlew :bench:test` — юнит-тесты офлайн-бенчмарка (JUnit 6).
- `./gradlew :bench:run --args="--input data/samples --recognizer touch --out build/bench-out"` — офлайн-прогон.
- `./gradlew :app:assembleDebug` — APK.
- `analysis/` — Python 3.12, зависимости в `analysis/requirements.txt`.
