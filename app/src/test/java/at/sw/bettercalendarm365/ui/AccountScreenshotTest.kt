package at.sw.bettercalendarm365.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import at.sw.bettercalendarm365.R
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import at.sw.bettercalendarm365.data.Account
import at.sw.bettercalendarm365.data.AccountState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-rDE-w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(dark: Boolean, form: Boolean) {
        compose.setContent {
            CalendarTheme(dark = dark, dynamic = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        SubScreenBar(if (form) R.string.add_account else R.string.accounts) {}
                        CompositionLocalProvider(LocalPageInAppBar provides true) {
                            if (form) AddAccount {} else AccountList(
                                listOf(Account("one", "Arbeit", "", "work.example", upn = "test@work.example",
                                    state = AccountState.SIGNED_IN, msalId = "fixture"),
                                    Account("two", "Projekt", "", "lab.example")),
                                busy = false, add = {}, action = { _, _ -> })
                        }
                    }
                }
            }
        }
        compose.onNodeWithText(if (form) "Kontobezeichnung" else "Angemeldet").assertIsDisplayed()
        val screen = if (form) "add" else "accounts"
        val mode = if (dark) "dark" else "light"
        compose.onRoot().captureRoboImage("$screen-de-$mode.png")
    }

    @Test fun accountsLight() = capture(false, false)
    @Test fun accountsDark() = capture(true, false)
    @Test fun addLight() = capture(false, true)
    @Test fun addDark() = capture(true, true)
}
