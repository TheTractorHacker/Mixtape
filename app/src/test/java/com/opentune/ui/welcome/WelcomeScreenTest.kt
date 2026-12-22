package com.opentune.ui.welcome

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.settings.AppSettings
import com.opentune.data.settings.ThemeMode
import com.opentune.data.settings.ThemeSettings
import com.opentune.ui.theme.OpenTuneTheme
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sign-in welcome: user name and password first, the other ways and the second address tucked away. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = android.app.Application::class)
class WelcomeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Before fun setUp() {
        AppSettings.init(ApplicationProvider.getApplicationContext())
        MusicAssistant.disconnect()
    }

    private fun show(dark: Boolean = false, fontScale: Float = 1f) {
        compose.setContent {
            OpenTuneTheme(ThemeSettings().copy(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, dynamicColor = false)) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                    Surface(color = MaterialTheme.colorScheme.background) { WelcomeScreen(onDone = {}) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun shows(text: String) = androidx.compose.ui.test.SemanticsMatcher("shows $text") {
        androidx.compose.ui.semantics.SemanticsProperties.EditableText.let { key -> if (key in it.config) it.config[key].text == text else false }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    @Test fun passwordIsTheDefault() {
        show()
        field("Server address").assertIsDisplayed()
        field("User name").assertIsDisplayed()
        field("Password").assertIsDisplayed()
        // The second address stays folded until asked for.
        assertTrue(compose.onAllNodes(hasText("Second address (optional)")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Sign in").assertIsNotEnabled()
        save("welcome-light")
    }

    @Test fun signInNeedsEverythingFilledAndPasswordCanBeShown() {
        show()
        field("Server address").performTextInput("http://127.0.0.1:1")
        field("User name").performTextInput("mum")
        compose.onNodeWithText("Sign in").assertIsNotEnabled()
        field("Password").performTextInput("hunter2")
        compose.onNodeWithText("Sign in").assertIsEnabled()
        // What's on screen is dots until asked for.
        compose.onNode(shows("hunter2")).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show password").performClick()
        compose.onNode(shows("hunter2")).assertExists()
        // Over http, the screen says what that means.
        compose.onNodeWithText("This address uses http", substring = true).assertExists()
    }

    @Test fun theOtherWaysAndTheSecondAddress() {
        show(dark = true)
        compose.onNodeWithText("Use a join code").performScrollTo().performClick()
        field("Join code").assertExists()
        compose.onNodeWithText("guest", substring = true).assertExists()
        compose.onNodeWithText("Use a token (advanced)").performScrollTo().performClick()
        field("Long-lived token").assertExists()
        compose.onNodeWithText("Connect").assertExists()
        compose.onNodeWithText("Use user name and password").performScrollTo().performClick()
        compose.onNodeWithText("Away from home? Add a second address").performScrollTo().performClick()
        compose.waitForIdle()
        field("Second address (optional)").assertExists()
        save("welcome-dark")
    }

    @Test fun aFailureIsExplainedNextToTheButton() {
        show()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        field("Server address").performTextReplacement("http://127.0.0.1:$port")
        field("User name").performTextInput("mum")
        field("Password").performTextInput("secret")
        compose.onNodeWithText("Sign in").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("Can't reach that address", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Can't reach that address", substring = true).assertIsDisplayed()
        save("welcome-error")
    }

    @Test fun largeTextStillFits() {
        show(fontScale = 2f)
        compose.onNodeWithText("Not now").performScrollTo().assertIsDisplayed()
        save("welcome-font2")
    }

    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    @Test fun landscape() {
        show()
        compose.onNodeWithText("Not now").performScrollTo().assertIsDisplayed()
        save("welcome-landscape")
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
