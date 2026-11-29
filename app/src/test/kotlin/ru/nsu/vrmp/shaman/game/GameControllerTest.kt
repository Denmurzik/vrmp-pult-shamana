package ru.nsu.vrmp.shaman.game

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.nsu.vrmp.shaman.core.game.GameConfig
import ru.nsu.vrmp.shaman.core.game.TrapType

class GameControllerTest {
    @Test
    fun `regular game starts with extra actions enabled`() {
        val controller = GameController(clockNanos = { 0L })

        assertFalse(controller.uiState.game.experimentMode)
    }

    @Test
    fun `proximity sets and clears hiding and volume presses toggle the trap`() {
        val controller = GameController(clockNanos = { 0L })

        controller.onProximityChanged(true)
        assertTrue(controller.uiState.game.isHidden)
        controller.onProximityChanged(false)
        assertFalse(controller.uiState.game.isHidden)

        assertTrue(controller.onVolumePressed())
        assertEquals(TrapType.AZURE, controller.uiState.game.activeTrap)
        assertTrue(controller.onVolumePressed())
        assertEquals(TrapType.AMBER, controller.uiState.game.activeTrap)
    }

    @Test
    fun `only a breath from the current round can clear fog`() {
        var now = 0L
        val controller = GameController(clockNanos = { now })
        val previousRoundStarted = controller.uiState.game.roundStartedAtNanos
        now = 1_000_000_000L
        controller.startNewRound()
        now = 19_000_000_000L
        controller.tick()
        assertTrue(controller.uiState.game.fogActive)

        controller.onBreathDetected(previousRoundStarted)
        assertTrue(controller.uiState.game.fogActive)
        controller.onBreathDetected(1_000_000_000L)
        assertFalse(controller.uiState.game.fogActive)
    }

    @Test
    fun `power refills mana between rounds and the next round keeps that mana`() {
        var now = 0L
        val controller = GameController(
            clockNanos = { now },
            config = GameConfig(roundDurationNanos = 1_000_000_000L, initialMana = 1, maxMana = 3),
        )

        controller.onChargerConnected()
        assertEquals(1, controller.uiState.game.mana)
        now = 1_000_000_000L
        controller.tick()
        assertTrue(controller.uiState.game.finished)
        assertFalse(controller.onVolumePressed())
        controller.startNewRound()
        assertEquals(1, controller.uiState.game.mana)

        now = 2_000_000_000L
        controller.onChargerConnected()
        assertEquals(3, controller.uiState.game.mana)
        controller.startNewRound()
        assertEquals(3, controller.uiState.game.mana)
    }

    @Test
    fun `volume keys fall through to Android in experiment mode`() {
        val controller = GameController(clockNanos = { 0L }, config = GameConfig(experimentMode = true))

        assertFalse(controller.onVolumePressed())
        assertEquals(TrapType.AMBER, controller.uiState.game.activeTrap)
    }
}
