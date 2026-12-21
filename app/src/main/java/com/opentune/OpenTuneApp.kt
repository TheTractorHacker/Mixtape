package com.opentune

import android.app.Application
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.pxOrElse
import com.opentune.data.ma.MusicAssistant
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.opentune.data.Http
import com.opentune.data.MusicRepository
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.ScreenCache
import okio.Path.Companion.toOkioPath

class OpenTuneApp : Application(), SingletonImageLoader.Factory {
    /**
     * Artwork on the app's shared HTTP client (warm connections to Google's
     * image hosts), a fifth of memory for decoded images and 100 MB on disk,
     * with a short cross-fade as each one lands.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Http.client }))
                add(coil3.svg.SvgDecoder.Factory())
                add(MaCoverInterceptor())
                add(coil3.map.Mapper<String, String> { data, _ -> com.opentune.data.library.LibraryArtwork.local(data) })
                // A cover on your own server is stored without credentials; sign it here.
                add(coil3.map.Mapper<String, String> { data, _ -> if (Subsonic.isCoverRef(data)) Subsonic.resolveCover(data) else null })
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(100L * 1024 * 1024)
                    .build()
            }
            .crossfade(200)
            .build()

    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after this is kept for Export diagnostics.
        com.opentune.data.CrashLog.install(this)
        // The crash screen runs in its own process and must not start the whole app again.
        if (android.os.Build.VERSION.SDK_INT >= 28 && getProcessName().endsWith(":crash")) return
        com.opentune.data.CrashLog.onCrash = { text ->
            startActivity(android.content.Intent(this, CrashActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(CrashActivity.TEXT, text))
            Thread.sleep(400)
        }
        // The home-screen widget follows the shared player service.
        com.opentune.data.AppHooks.onPlayerChanged = { context, player -> com.opentune.widget.NowPlayingWidget.refresh(context, player) }
        com.opentune.data.AppHooks.onPlayerStopped = { context -> com.opentune.widget.NowPlayingWidget.stopped(context) }
        java.util.Locale.setDefault(com.opentune.ui.theme.AppLanguages.wrap(this).resources.configuration.locales[0])
        // The words on every screen, in the chosen language (the phone's own when none is chosen).
        com.opentune.i18n.Tr.use(this, com.opentune.ui.theme.AppLanguages.selected(this).tag)
        com.opentune.data.Core.init(this)
        // Spotify's personal song radio, when Spotify is connected; the cookie stays with the WebView.
        com.opentune.data.spotify.SpotifyWebPlayer.account = {
            if (com.opentune.ui.spotify.SpotifyConnection.connected.value) com.opentune.ui.spotify.SpotifyConnection.cookie() else null
        }
        // Last session's Home, shown at once and refreshed in the background.
        MusicRepository.init(this)?.let { ScreenCache.put("home:${com.opentune.data.settings.AppSettings.playback.value.recommender.name}", it, at = 0L) }
        // After history, library, downloads and account: they tell an existing user from a new one.
        com.opentune.data.Welcome.settle(this)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone's language changed: follow it, when the app is set to.
        com.opentune.i18n.Tr.use(this, com.opentune.ui.theme.AppLanguages.selected(this).tag)
    }
}

/**
 * A Music Assistant cover, asked for at the size it's drawn at. Cached under the server's id and the cover,
 * not the URL, so the other address of the same server finds what's already there.
 */
private class MaCoverInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val ref = chain.request.data as? String
        if (ref == null || !MusicAssistant.isCoverRef(ref) || com.opentune.data.library.LibraryArtwork.local(ref) != null) return chain.proceed()
        // The original size, or one not known, is the largest the server makes.
        val wanted = maxOf(chain.size.width.pxOrElse { 1024 }, chain.size.height.pxOrElse { 1024 })
        val size = MusicAssistant.coverSize(wanted)
        val url = MusicAssistant.resolveCover(ref, size) ?: return chain.proceed()
        val key = "${MusicAssistant.server.value?.serverId}/$ref@$size"
        val request = chain.request.newBuilder().data(url).diskCacheKey(key)
        if (chain.request.memoryCacheKey == null) request.memoryCacheKey(key)
        return chain.withRequest(request.build()).proceed()
    }
}
