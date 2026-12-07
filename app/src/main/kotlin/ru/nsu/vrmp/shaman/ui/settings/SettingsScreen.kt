package ru.nsu.vrmp.shaman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.settings.AppSettings
import ru.nsu.vrmp.shaman.settings.inputModeLabel
import ru.nsu.vrmp.shaman.ui.components.ScreenHeader
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import java.util.Locale

/**
 * Recognizer & input profile settings screen matching `docs/stage2-3/screens/settings.png`.
 */
@Composable
fun SettingsScreen(
    initialSettings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onOpenSensors: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    var draft by remember(initialSettings) { mutableStateOf(initialSettings) }
    var savedBannerVisible by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Настройки распознавателя",
            onBack = onBack,
        )

        Text(
            text = "Способ управления",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InputCondition.entries.forEach { mode ->
                val selected = draft.inputMode == mode
                val onSelect = {
                    draft = draft.copy(inputMode = mode)
                    savedBannerVisible = false
                }
                val padding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                if (selected) {
                    Button(
                        onClick = onSelect,
                        contentPadding = padding,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = inputModeLabel(mode),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onSelect,
                        contentPadding = padding,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = inputModeLabel(mode),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Text(
            text = "Параметры порогов и DTW",
            style = MaterialTheme.typography.titleSmall,
            color = colors.primary,
        )

        SliderCard(
            title = "Порог рывка вверх",
            valueLabel = String.format(Locale.US, "%.1f м/с²", draft.flickStartThreshold),
            value = draft.flickStartThreshold.toFloat(),
            valueRange = AppSettings.MIN_FLICK_THRESHOLD.toFloat()..AppSettings.MAX_FLICK_THRESHOLD.toFloat(),
            onValueChange = {
                draft = draft.copy(flickStartThreshold = it.toDouble())
                savedBannerVisible = false
            },
        )

        SliderCard(
            title = "Угол круга изгнания",
            valueLabel = String.format(Locale.US, "%.0f°", draft.banishAngleDeg),
            value = draft.banishAngleDeg.toFloat(),
            valueRange = AppSettings.MIN_BANISH_ANGLE_DEG.toFloat()..AppSettings.MAX_BANISH_ANGLE_DEG.toFloat(),
            onValueChange = {
                draft = draft.copy(banishAngleDeg = it.toDouble())
                savedBannerVisible = false
            },
        )

        SliderCard(
            title = "Порог расстояния DTW",
            valueLabel = String.format(Locale.US, "%.2f", draft.dtwRejectThreshold),
            value = draft.dtwRejectThreshold.toFloat(),
            valueRange = AppSettings.MIN_DTW_THRESHOLD.toFloat()..AppSettings.MAX_DTW_THRESHOLD.toFloat(),
            onValueChange = {
                draft = draft.copy(dtwRejectThreshold = it.toDouble())
                savedBannerVisible = false
            },
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainer,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Отладочный оверлей сигналов",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Живые графики IMU и события арбитра",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = draft.debugOverlayEnabled,
                    onCheckedChange = {
                        draft = draft.copy(debugOverlayEnabled = it)
                        savedBannerVisible = false
                    },
                )
            }
        }

        if (savedBannerVisible) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.tertiaryContainer,
            ) {
                Text(
                    text = "Профиль сохранён: ${inputModeLabel(draft.inputMode)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        FilledTonalButton(
            onClick = onOpenSensors,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Text("Проверить датчики (IMU)")
        }

        Button(
            onClick = {
                onSave(draft)
                savedBannerVisible = true
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
        ) {
            Text("Сохранить профиль")
        }
    }
}

@Composable
private fun SliderCard(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                )
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.primary,
                )
            }
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    ShamanTheme(darkTheme = true) {
        Surface {
            SettingsScreen(
                initialSettings = AppSettings(inputMode = InputCondition.THRESHOLD, debugOverlayEnabled = true),
                onSave = {},
                onOpenSensors = {},
                onBack = {},
            )
        }
    }
}
