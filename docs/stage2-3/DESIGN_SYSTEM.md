# Дизайн-система и макеты экранов «Пульта шамана»

Документ описывает дизайн-систему Material 3 Expressive (задача `#32`) и макеты экранов приложения (задача `#33`), синхронизированные с кодом [`Theme.kt`](../../app/src/main/kotlin/ru/nsu/vrmp/shaman/ui/theme/Theme.kt).

## Файл Figma

- **Файл проекта:** [Пульт шамана — интерфейс ТЗ](https://www.figma.com/design/tTTyiXvLxIq4HonFBhJd1B)
- **Страница «Дизайн-система»:** [Обзор дизайн-системы](https://www.figma.com/design/tTTyiXvLxIq4HonFBhJd1B?node-id=6-11334)
- **Страница «Экраны»:** [Обзор экранов](https://www.figma.com/design/tTTyiXvLxIq4HonFBhJd1B?node-id=8-208)

## Маппинг на `MaterialExpressiveTheme`

Корневая тема задаётся в `ShamanTheme` (`MaterialExpressiveTheme(colorScheme = ..., motionScheme = MotionScheme.expressive(), shapes = ShamanShapes)`).

### Цветовые роли (`ShamanDarkColorScheme` / `ShamanLightColorScheme`)

В светлой теме базовые роли (`onSurface`, `secondary`, `error` и др.) берутся из `expressiveLightColorScheme()` с проектными акцентами `primary`, `tertiary` и `surface*` из таблицы ниже.

| Роль M3 | Dark | Light | Назначение в UI |
|---|---|---|---|
| `surface` / `onSurface` | `#141118` / `#E9E2EE` | `#FAF6FF` / `#1D1B20` | Фон экранов и радара, основной текст |
| `surfaceContainer` / `onSurfaceVariant` | `#1E1926` / `#C9C1D2` | `#F1EBF8` / `#49454E` | Карточки метрик, радар, панели настроек, подписи |
| `surfaceContainerHigh` / `outline` | `#272130` / `#6A5F78` | `#E8DFF2` / `#7A757F` | Чипы HUD, нейтральные баннеры, контуры и кольца |
| `primary` / `onPrimary` | `#D8B9FF` / `#3E1E6B` | `#5D3B8C` / `#FFFFFF` | Основные кнопки, ось луча, активные акценты |
| `primaryContainer` / `onPrimaryContainer` | `#4B3274` / `#EFDBFF` | `#EFDBFF` / `#23004E` | Тональные кнопки, состояние `CANDIDATE` |
| `secondary` / `secondaryContainer` | `#CBBFD9` / `#3E354B` | `#625B71` / `#E8DEF8` | Второстепенные действия и группировка |
| `tertiary` / `tertiaryContainer` | `#F3C26B` / `#4A3520` | `#8B5D00` / `#FFDFB0` | Блуждающий дух, туман, баннеры `CONFIRMED` |
| `error` / `errorContainer` | `#FFB4AB` / `#5C181D` | `#B3261E` / `#F9DEDC` | Злой дух (ромб), ошибки, баннер атаки духа |

### Типографика, формы, отступы и motion

- **Типографика:** Roboto (`display` 44/48 Bold, `headline` 32/38 Medium, `title` 22/28 Medium, `body` 16/24 Regular, `label` 14/20 Medium, `small` 12/16 Medium).
- **Формы (`ShamanShapes`):** `small = 12 dp` (чипы), `medium = 16 dp` (карточки метрик и настроек), `large = 24 dp` (баннеры статуса, диалоги), `extraLarge = 28 dp` (панель радара, иллюстрации), `full` (кнопки-капсулы, полоса жестов). Expressive-геометрия: ромб злого духа на радаре и волнистый индикатор прогресса.
- **Сетка и отступы:** шаг `4 dp` (`4, 8, 12, 16, 24, 32 dp`).
- **Motion:** `MotionScheme.expressive()` — быстрые пружины для отклика на жесты/нажатия (`fastSpatialSpec`), пространственные переходы (`defaultSpatialSpec`) и смена баннеров `AnimatedContent` по жизненному циклу арбитра (`CANDIDATE` → `CONFIRMED` → окно отмены 2 с / блок 400 мс).
- **Библиотечные и проектные компоненты:** `Action/filled`, `Action/tonal`, `Action/outlined`, `Navigation/Panel`, `Bar/ScreenHeader`, `Bar/HudChip`, `Status/Command`, `Status/Candidate`, `Status/Error`, `Form/Readout`, `Game/Readout`, `Game/Radar`, `Game/Radar · Evil & Fog`, `Illustration/GestureGuide`, `Settings/SliderCard`, `Settings/ToggleCard`, `Progress/Linear`, `System/GestureBar` + образцы Material 3 Design Kit (`Button`, `ButtonGroup`, `FAB`, `FloatingToolbar`, `TextField`, `Slider`, `Switch`, `LinearWavyProgressIndicator`, `Basic dialog`).

## Экспортированные PNG

- [Дизайн-система](screens/design-system.png)

| Экран | Файл | Основные элементы |
|---|---|---|
| Главное меню | [menu.png](screens/menu.png) | Превью радара, «Играть», «Тренировка», «Эксперимент», «Запись датасета», «Настройки», текущий способ ввода |
| Раунд игры (жесты) | [game.png](screens/game.png) | Радар в тумане (`±7.5°`), злой дух, время, жизни, мана, ловушка, индикаторы `CANDIDATE` / `CONFIRMED` / отмена `≤ 2 с` |
| Тач-режим игры | [game-touch.png](screens/game-touch.png) | Свайп-радар (`±15°`), подсказка цели, статус команды и кнопки «Поймать», «Изгнать», «Отмена (1.6 с)» |
| Калибровка | [calibration.png](screens/calibration.png) | Шаг 1/3 (нулевое направление), следующие шаги (5 повторов IMU для DTW, проверка камеры) |
| Тренажёр жестов | [training.png](screens/training.png) | Команда «Поймать духа», иллюстрация рывка, счётчик «2 из 3», волнистый прогресс, кнопка «Выполнить: Поймать» |
| Эксперимент | [experiment.png](screens/experiment.png) | Код участника `P01`, позиция `2 / 4`, сид `1201`, латинский квадрат, блок тренировки и задания |
| Итоги эксперимента | [results.png](screens/results.png) | Сводка по 4 блокам и условиям, кнопка «Экспортировать» |
| Настройки распознавателя | [settings.png](screens/settings.png) | `ButtonGroup` способа ввода, слайдеры порогов/DTW, `Switch` отладочного оверлея, проверка датчиков |
