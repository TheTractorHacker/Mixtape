package com.opentune.desktop.mx

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Pictures of the window, drawn offscreen into -Dmixtape.shots=<folder> against a real server. */
@OptIn(ExperimentalComposeUiApi::class)
class ShotsTest {
    private class NullSink : PcmSink {
        var bytes = 0L
        override fun write(buffer: ByteArray, length: Int) { bytes += length; Thread.sleep(3) }
        override fun pause() {}
        override fun resume() {}
        override fun flush() {}
        override fun close() {}
        override fun framesPlayed() = bytes / 4
    }

    private fun shot(dir: File, name: String, seconds: Int) {
        val scene = ImageComposeScene(1180, 760, Density(1f), coroutineContext = Dispatchers.Default) { MixtapeApp() }
        val end = System.currentTimeMillis() + seconds * 1000L
        var t = 0L
        while (System.currentTimeMillis() < end) { scene.render(t); t += 50_000_000; Thread.sleep(50) }
        File(dir, "$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }

    @Test fun pictures() {
        val dir = System.getProperty("mixtape.shots")?.let(::File)
        assumeTrue(dir != null)
        dir!!.mkdirs()
        val url = System.getenv("MA_LIVE_URL"); val token = System.getenv("MA_LIVE_TOKEN")
        assumeTrue(url != null && token != null)
        Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
        SingletonImageLoader.setSafe { context -> ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }.build() }
        playerFactory = { Player { NullSink() } }
        shot(dir, "1-connect", 2)
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val songs = runBlocking { MusicAssistant.tracks(limit = 6) }
        CoverTint.forced = Color(0xFF6B3A1E)
        UiSettings.mode.value = ThemeMode.DARK
        player.playQueue(songs, 0)
        Thread.sleep(4000)
        shot(dir, "2-home", 4)
        debugStart = Page.Settings
        shot(dir, "3-settings", 3)
        debugStart = Page.Songs
        shot(dir, "4-songs", 4)
        debugStart = Page.Home; debugNowPlaying = true
        shot(dir, "5-nowplaying", 6)
        val lyric = songs.first { it.title.contains("Lyrics") }
        player.playQueue(listOf(lyric), 0)
        Thread.sleep(9000)
        shot(dir, "6-lyrics", 4)
        player.stop(); com.opentune.data.ma.MaPlayback.release()
    }
}
