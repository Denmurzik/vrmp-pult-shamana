package ru.nsu.vrmp.shaman

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import ru.nsu.vrmp.shaman.ui.calibration.CalibrationRoute
import ru.nsu.vrmp.shaman.ui.dataset.DatasetRoute
import ru.nsu.vrmp.shaman.ui.experiment.ExperimentRoute
import ru.nsu.vrmp.shaman.ui.game.GameRoute
import ru.nsu.vrmp.shaman.ui.sensors.SensorsRoute
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import ru.nsu.vrmp.shaman.ui.training.TrainingRoute

enum class AppDestination(val label: String) {
    GAME("Игра"),
    TRAINING("Тренировка"),
    CALIBRATION("Калибровка"),
    EXPERIMENT("Эксперимент"),
    DATASET("Датасет"),
    SENSORS("Датчики"),
}

class MainActivity : ComponentActivity() {
    private var gameVolumeHandler: (() -> Boolean)? = null
    private val handledVolumeKeys = mutableSetOf<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShamanTheme(darkTheme = true) {
                ShamanRoot(lifecycle) { gameVolumeHandler = it }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (key == KeyEvent.KEYCODE_VOLUME_DOWN || key == KeyEvent.KEYCODE_VOLUME_UP) {
            when (event.action) {
                KeyEvent.ACTION_UP -> if (handledVolumeKeys.remove(key)) return true
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    handledVolumeKeys.remove(key)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        gameVolumeHandler?.invoke() == true
                    ) {
                        handledVolumeKeys += key
                        return true
                    }
                } else if (key in handledVolumeKeys) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun ShamanRoot(lifecycle: Lifecycle, setGameVolumeHandler: ((() -> Boolean)?) -> Unit) {
    var destination by rememberSaveable { mutableStateOf(AppDestination.GAME) }

    Scaffold(
        bottomBar = {
            PrimaryScrollableTabRow(
                selectedTabIndex = destination.ordinal,
            ) {
                AppDestination.entries.forEach { item ->
                    Tab(
                        selected = destination == item,
                        onClick = { destination = item },
                        text = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (destination) {
                AppDestination.GAME -> GameRoute(lifecycle, setGameVolumeHandler)
                AppDestination.TRAINING -> TrainingRoute()
                AppDestination.CALIBRATION -> CalibrationRoute()
                AppDestination.EXPERIMENT -> ExperimentRoute()
                AppDestination.DATASET -> DatasetRoute()
                AppDestination.SENSORS -> SensorsRoute()
            }
        }
    }
}
