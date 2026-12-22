package com.opentune.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.opentune.data.model.ShelfItem
import com.opentune.data.model.Song
import com.opentune.ui.home.SpeedDialSection
import com.opentune.ui.home.speedDialColumns
import com.opentune.ui.home.speedDialRows
import com.opentune.ui.player.MiniPlayer
import com.opentune.ui.player.SkipGlyph
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home's chrome and Speed dial at the usual and the largest text, upright and on its side. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = android.app.Application::class)
class LargeTextScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val tabs = listOf(
        ChromeTab("Home", Icons.Outlined.Home, Icons.Rounded.Home),
        ChromeTab("Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    )
    private val song = Song("v", "Here Comes the Sun", "The Beatles", null)
    private val items = listOf("Here Comes the Sun", "Bedtime stories for children", "Abbey Road", "Sunday morning", "Dad's favourites",
        "Christmas songs", "Kitchen dancing", "Bohemian Rhapsody", "Road trip").mapIndexed { i, t -> ShelfItem(t, "", null, "v$i", null) }

    @Before fun settings() = com.opentune.data.settings.AppSettings.init(compose.activity)

    @Composable
    private fun Home(fontScale: Float) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MaterialTheme(darkColorScheme(primary = Color(0xFFFF8A65))) {
                Surface(color = Color(0xFF0B0B0E), contentColor = Color.White) {
                    val config = LocalConfiguration.current
                    val wide = config.screenWidthDp >= 600
                    val mini: @Composable (Modifier) -> Unit = { m ->
                        MiniPlayer(song, true, false, true, { 0.4f }, {}, {}, {}, {}, modifier = m)
                    }
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.padding(start = if (wide) railGutter() else 0.dp)) {
                            SpeedDialSection(items, "Sam", null, {}, {})
                        }
                        if (wide) {
                            NavRail(tabs, 0, {}, false, {}, Modifier.align(Alignment.CenterStart))
                            val max = miniBarMaxWidthDp(config.screenHeightDp, fontScale)
                            Column(Modifier.align(Alignment.BottomCenter).padding(start = railGutter()).fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.End) {
                                mini((max?.let { Modifier.widthIn(max = it.dp) } ?: Modifier).fillMaxWidth().height(chromeMiniHeight()))
                            }
                        } else {
                            // Folded as a scroll would leave it: large text keeps it open.
                            BottomChrome(fontScale > 1f, tabs, 0, {}, {}, false, {}, mini = { _, m -> mini(m) },
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                        }
                    }
                }
            }
        }
    }

    private fun shot(name: String, fontScale: Float) {
        compose.setContent { Home(fontScale) }
        compose.waitForIdle()
        save(name)
    }

    private fun save(name: String) {
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val file = File("build/screenshots/large-text/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun usualText() = shot("portrait-1", 1f)

    @Test fun largestText() {
        shot("portrait-2", 2f)
        compose.onNodeWithText("The Beatles").assertIsDisplayed()
        compose.onNodeWithText("Library").assertIsDisplayed()
    }

    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    @Test fun sideways() = shot("landscape-1", 1f)

    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    @Test fun sidewaysLargestText() = shot("landscape-2", 2f)

    /** Previous and Next in the player: a triangle against a bar, not two triangles. */
    @Test fun skipGlyphs() {
        compose.setContent {
            androidx.compose.foundation.layout.Row(Modifier.padding(24.dp)) {
                SkipGlyph(false, 0, Color.Black, false, Modifier.padding(12.dp).size(96.dp))
                SkipGlyph(true, 0, Color.Black, false, Modifier.padding(12.dp).size(96.dp))
            }
        }
        compose.waitForIdle()
        save("skip")
    }

    @Test fun tilesAndSizes() {
        assertEquals(3, speedDialColumns(360f, 1f))
        assertEquals(3, speedDialColumns(411f, 1.15f))
        assertEquals(2, speedDialColumns(411f, 1.5f))
        assertEquals(2, speedDialColumns(360f, 2f))
        assertEquals(5, speedDialColumns(795f, 1f))
        assertEquals(3, speedDialColumns(770f, 2f))
        assertEquals(3, speedDialRows(891, 2f))
        assertEquals(2, speedDialRows(411, 1f))
        assertEquals(1, speedDialRows(411, 2f))
        assertEquals(64f, miniPlayerHeightDp(20f, 16f))
        assertEquals(84f, miniPlayerHeightDp(40f, 32f))
        assertEquals(64f, dockHeightDp(16f))
        assertEquals(79f, dockHeightDp(32f))
        assertEquals(null, miniBarMaxWidthDp(800, 2f))
        assertEquals(360, miniBarMaxWidthDp(411, 1f))
    }

    private fun assertEquals(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)
}
