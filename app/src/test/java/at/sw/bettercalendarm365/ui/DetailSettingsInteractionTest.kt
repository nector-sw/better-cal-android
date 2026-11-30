package at.sw.bettercalendarm365.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
class DetailSettingsInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hiddenMeetingInstructionsCanBeReadAndCollapsed() {
        val body = "Thema\nMicrosoft Teams Need help? Join the meeting now"
        compose.setContent { EventDescription(body) }
        compose.onNodeWithText("Thema").assertExists()
        compose.onNodeWithText(body).assertDoesNotExist()
        compose.onNodeWithText("Mehr anzeigen").performClick()
        compose.onNodeWithText(body).assertExists()
        compose.onNodeWithText("Weniger anzeigen").performClick()
        compose.onNodeWithText(body).assertDoesNotExist()
    }

    @Test fun offlineDisablesBothManualSyncActions() {
        compose.setContent { SyncSettingsContent(30, null, false, false, {}, {}, online = false) }
        compose.onNodeWithText("Cache leeren").assertIsNotEnabled()
        compose.onNodeWithText("Jetzt vollständig synchronisieren").assertIsNotEnabled()
    }

    @Test fun onlyConfirmedClearResetsTheCache() {
        val actions = mutableListOf<Boolean>()
        compose.setContent { SyncSettingsContent(30, null, false, false, {}, { actions.add(it) }) }
        compose.onNodeWithText("Cache leeren").performClick()
        compose.onNodeWithText("Abbrechen").performClick()
        assertTrue(actions.isEmpty())
        compose.onNodeWithText("Jetzt vollständig synchronisieren").performClick()
        compose.onNodeWithText("Cache leeren").performClick()
        compose.onNode(hasText("Cache leeren") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf(false, true), actions)
    }
}
