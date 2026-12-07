package ru.nsu.vrmp.shaman

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import ru.nsu.vrmp.shaman.calibration.FileCalibrationStore
import ru.nsu.vrmp.shaman.settings.FileSettingsStore
import ru.nsu.vrmp.shaman.ui.calibration.CalibrationRoute
import ru.nsu.vrmp.shaman.ui.dataset.DatasetRoute
import ru.nsu.vrmp.shaman.ui.experiment.ExperimentRoute
import ru.nsu.vrmp.shaman.ui.game.GameRoute
import ru.nsu.vrmp.shaman.ui.menu.MenuScreen
import ru.nsu.vrmp.shaman.ui.sensors.SensorsRoute
import ru.nsu.vrmp.shaman.ui.settings.SettingsScreen
import ru.nsu.vrmp.shaman.ui.theme.ShamanTheme
import ru.nsu.vrmp.shaman.ui.training.TrainingRoute

enum class AppDestination(val label: String) {
    MENU("Меню"),
    GAME("Игра"),
    TRAINING("Тренировка"),
    CALIBRATION("Калибровка"),
    EXPERIMENT("Эксперимент"),
    DATASET("Датасет"),
    SETTINGS("Настройки"),
    SENSORS("Датчики"),
}

class MainActivity : ComponentActivity() {
    private var gameVolumeHandler: (() -> Boolean)? = null
    private val handledVolumeKeys = mutableSetOf<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent {
            ShamanTheme(darkTheme = true) {
                ShamanRoot(lifecycle) { gameVolumeHandler = it }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.repeatCount > 0) {
                if (keyCode in handledVolumeKeys) return true
            } else {
                handledVolumeKeys.remove(keyCode)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    gameVolumeHandler?.invoke() == true
                ) {
                    handledVolumeKeys += keyCode
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        handledVolumeKeys.remove(keyCode) || super.onKeyUp(keyCode, event)
}

@Composable
private fun ShamanRoot(lifecycle: Lifecycle, setGameVolumeHandler: ((() -> Boolean)?) -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val settingsStore = remember(appContext) { FileSettingsStore(appContext) }
    val calibrationStore = remember(appContext) { FileCalibrationStore(appContext) }

    var settings by remember { mutableStateOf(settingsStore.load()) }
    var calibrationProfile by remember { mutableStateOf(calibrationStore.load()) }
    var destination by rememberSaveable { mutableStateOf(AppDestination.MENU) }

    val navigateBack: () -> Unit = {
        when (destination) {
            AppDestination.SENSORS -> destination = AppDestination.SETTINGS
            AppDestination.CALIBRATION -> {
                calibrationProfile = calibrationStore.load()
                destination = AppDestination.MENU
            }
            AppDestination.MENU -> Unit
            else -> destination = AppDestination.MENU
        }
    }

    BackHandler(enabled = destination != AppDestination.MENU, onBack = navigateBack)

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (destination) {
                AppDestination.MENU -> MenuScreen(
                    inputMode = settings.inputMode,
                    onPlay = { destination = AppDestination.GAME },
                    onTraining = { destination = AppDestination.TRAINING },
                    onExperiment = { destination = AppDestination.EXPERIMENT },
                    onDataset = { destination = AppDestination.DATASET },
                    onSettings = { destination = AppDestination.SETTINGS },
                    onCalibration = { destination = AppDestination.CALIBRATION },
                )

                AppDestination.GAME -> GameRoute(
                    lifecycle = lifecycle,
                    setVolumeHandler = setGameVolumeHandler,
                    settings = settings,
                    calibrationProfile = calibrationProfile,
                    onBack = navigateBack,
                )

                AppDestination.TRAINING -> TrainingRoute(
                    lifecycle = lifecycle,
                    settings = settings,
                    calibrationProfile = calibrationProfile,
                    onBack = navigateBack,
                )

                AppDestination.CALIBRATION -> CalibrationRoute(
                    onBack = navigateBack,
                )

                AppDestination.EXPERIMENT -> ExperimentRoute(
                    lifecycle = lifecycle,
                    settings = settings,
                    calibrationProfile = calibrationProfile,
                    onBack = navigateBack,
                )

                AppDestination.DATASET -> DatasetRoute(
                    onBack = navigateBack,
                )

                AppDestination.SETTINGS -> SettingsScreen(
                    initialSettings = settings,
                    onSave = { updated ->
                        settingsStore.save(updated)
                        settings = updated
                    },
                    onOpenSensors = { destination = AppDestination.SENSORS },
                    onBack = navigateBack,
                )

                AppDestination.SENSORS -> SensorsRoute(
                    lifecycle = lifecycle,
                    onBack = navigateBack,
                )
            }
        }
    }
}
