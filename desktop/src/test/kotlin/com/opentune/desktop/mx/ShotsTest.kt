package com.opentune.desktop.mx

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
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
    private fun shot(dir: File, name: String, seconds: Int, before: () -> Unit = {}) {
        val scene = ImageComposeScene(1180, 760, Density(1f), coroutineContext = Dispatchers.Default) { MixtapeApp() }
        before()
        val end = System.currentTimeMillis() + seconds * 1000L
        var t = 0L
        while (System.currentTimeMillis() < end) { scene.render(t); t += 50_000_000; Thread.sleep(50) }
        val data = scene.render(t).encodeToData(EncodedImageFormat.PNG)!!
        File(dir, "$name.png").writeBytes(data.bytes)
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
        shot(dir, "1-connect", 2)
        runBlocking { MusicAssistant.connect(url!!, token!!).getOrThrow() }
        shot(dir, "2-home", 8)
    }
}
