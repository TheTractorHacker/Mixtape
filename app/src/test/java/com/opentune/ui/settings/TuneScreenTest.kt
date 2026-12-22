package com.opentune.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.opentune.data.reco.DiscoveryTaste
import com.opentune.data.reco.TunePicks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Large text on a phone held sideways, with no server: everything is still reachable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w800dp-h360dp-land-xhdpi", fontScale = 2f, application = android.app.Application::class)
class TuneScreenTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @After fun clear() = DiscoveryTaste.reset()

    @Test fun aGenrePickIsCountedOnTheDoneButton() {
        var done = false
        compose.setContent { MaterialTheme { TuneScreen(onDismiss = { done = true }) } }
        compose.waitUntil(20_000) {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Genres"))
            compose.onAllNodes(hasText(TunePicks.GENRES.first())).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Rock"))
        compose.onNodeWithText("Rock").performClick()
        compose.onNodeWithText("Done · 1 picked").performClick()
        assertEquals(listOf("Rock"), DiscoveryTaste.profile.value.genres)
        assertEquals(true, done)
    }
}
