package eu.kanade.tachiyomi.ui.player.engine

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlayerAccessibilityPolicyTest {
    @Test
    fun `touch exploration keeps visible playback controls available for navigation`() {
        assertTrue(PlaybackResilienceController.shouldAutoHideControls(true, true, false, false))
        assertFalse(PlaybackResilienceController.shouldAutoHideControls(true, true, false, false, true))
    }
}
