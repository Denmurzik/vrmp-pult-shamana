package ru.nsu.vrmp.shaman.ui.menu

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ru.nsu.vrmp.shaman.core.experiment.InputCondition
import ru.nsu.vrmp.shaman.settings.inputModeChipLabel
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme

/**
 * Main Menu screen matching `docs/stage2-3/screens/menu.png` and `DESIGN_SYSTEM.md`.
 */
@Composable
fun MenuScreen(
    inputMode: InputCondition,
    onPlay: () -> Unit,
    onTraining: () -> Unit,
    onExperiment: () -> Unit,
    onDataset: () -> Unit,
    onSettings: () -> Unit,
    onCalibration: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Охота на духов",
            style = MaterialTheme.typography.labelLarge,
            color = colors.primary,
        )
        Text(
            text = "Пульт шамана",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
        )
        Text(
            text = "Найди духа по радару, звуку и вибрации.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            RadarPreviewIllustration(
                modifier = Modifier
                    .size(176.dp)
                    .semantics { contentDescription = "Превью радара сканера духов" },
            )
        }

        Button(
            onClick = onPlay,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
        ) {
            Text("Играть", style = MaterialTheme.typography.titleSmall)
        }

        FilledTonalButton(
            onClick = onTraining,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
        ) {
            Text("Тренировка", style = MaterialTheme.typography.titleSmall)
        }

        Surface(
            onClick = onExperiment,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp),
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Эксперимент",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Запустить исследовательскую сессию",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Text(
                    text = "→",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.primary,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onCalibration,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
            ) {
                Text("Калибровка", maxLines = 1)
            }
            OutlinedButton(
                onClick = onDataset,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp),
            ) {
                Text("Датасет", maxLines = 1)
            }
        }

        OutlinedButton(
            onClick = onSettings,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
        ) {
            Text(
                text = "Настройки · ${inputModeChipLabel(inputMode)}",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RadarPreviewIllustration(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier = modifier) {
        val radius = size.minDimension * 0.48f
        val center = Offset(size.width / 2f, size.height / 2f)

        drawCircle(
            color = colors.surfaceContainer,
            radius = radius,
            center = center,
        )

        // Cone sector (±15° around top)
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        drawArc(
            color = colors.primary.copy(alpha = 0.22f),
            startAngle = -105f,
            sweepAngle = 30f,
            useCenter = true,
            topLeft = topLeft,
            size = arcSize,
        )

        // Concentric rings
        val ringColor = colors.outline.copy(alpha = 0.35f)
        listOf(1.0f, 0.72f, 0.44f, 0.20f).forEach { fraction ->
            drawCircle(
                color = ringColor,
                radius = radius * fraction,
                center = center,
                style = Stroke(width = if (fraction == 1.0f) 1.5.dp.toPx() else 1.dp.toPx()),
            )
        }

        // Crosshairs
        val axisColor = colors.outline.copy(alpha = 0.25f)
        drawLine(
            color = axisColor,
            start = Offset(center.x - radius, center.y),
            end = Offset(center.x + radius, center.y),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = axisColor,
            start = Offset(center.x, center.y - radius),
            end = Offset(center.x, center.y + radius),
            strokeWidth = 1.dp.toPx(),
        )

        // Beam center line
        drawLine(
            color = colors.primary.copy(alpha = 0.7f),
            start = center,
            end = Offset(center.x, center.y - radius),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )

        // Glowing wandering spirit marker inside the cone
        val spiritPos = Offset(center.x, center.y - radius * 0.58f)
        drawCircle(
            color = colors.tertiary.copy(alpha = 0.28f),
            radius = 16.dp.toPx(),
            center = spiritPos,
        )
        drawCircle(
            color = colors.tertiary,
            radius = 7.dp.toPx(),
            center = spiritPos,
        )

        // Center dot
        drawCircle(
            color = colors.primary,
            radius = 4.dp.toPx(),
            center = center,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MenuScreenPreview() {
    ShamanTheme(darkTheme = true) {
        Surface {
            MenuScreen(
                inputMode = InputCondition.THRESHOLD,
                onPlay = {},
                onTraining = {},
                onExperiment = {},
                onDataset = {},
                onSettings = {},
                onCalibration = {},
            )
        }
    }
}
