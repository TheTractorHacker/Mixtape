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
        override fun write(buffer: ByteArray, length: Int) { bytes += length; Thread.sleep((length * 1000L / 176_400).coerceAtLeast(1)) }  // real time, like a sound card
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
        UiSettings.mode.value = ThemeMode.DARK
        shot(dir, "dark-0-connect", 2)
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        val songs = runBlocking { MusicAssistant.tracks(limit = 60) }
        // A few hearts, so Liked has something in it.
        songs.filter { it.title in setOf("Midnight Drive", "Honey", "Origami", "Liftoff", "Velvet") }.forEach { runBlocking { MusicAssistant.setFavorite(it.videoId, true) } }
        val start = songs.first { it.title == "Midnight Drive" }
        val queue = listOf(start) + songs.filter { it.videoId != start.videoId && it.title != "Tone 1" && !it.title.startsWith("Tone") }
        player.playQueue(queue, 0)
        Thread.sleep(4000)
        val albums = runBlocking { MusicAssistant.albums(limit = 50) }
        val artists = runBlocking { MusicAssistant.artists(limit = 50) }
        val album = albums.first { it.title == "Neon Hours" }
        for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            val m = mode.name.lowercase()
            UiSettings.mode.value = mode
            debugNowPlaying = false
            val pages = listOf(
                "1-home" to Page.Home, "2-songs" to Page.Songs, "3-liked" to Page.Liked, "4-albums" to Page.Albums, "5-artists" to Page.Artists,
                "6-playlists" to Page.Playlists, "7-search" to Page.Search("a"), "8-album" to Page.Detail(album.browseId, album.type, album.title),
                "9-settings" to Page.Settings,
            )
            for ((name, page) in pages) { debugStart = page; shot(dir, "$m-$name", 4) }
            debugStart = Page.Home; debugNowPlaying = true
            shot(dir, "$m-10-nowplaying", 5)
        }
        debugNowPlaying = false
        // Paused with a queue: Home offers to pick up where it was left.
        player.toggle()
        Thread.sleep(300)
        check(!player.state.value.playing) { "pause did not take" }
        debugStart = Page.Home
        for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) { UiSettings.mode.value = mode; shot(dir, "${mode.name.lowercase()}-11-home-paused", 4) }
        // A song that has lyrics: two columns.
        val lyric = songs.first { it.title.contains("Lyrics") }
        UiSettings.mode.value = ThemeMode.DARK
        player.playQueue(listOf(lyric), 0)
        Thread.sleep(9000)
        debugNowPlaying = true
        shot(dir, "dark-12-lyrics", 4)
        debugNowPlaying = false
        player.stop(); com.opentune.data.ma.MaPlayback.release()
    }
}
