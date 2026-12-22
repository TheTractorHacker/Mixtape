package com.opentune.desktop.mx

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.opentune.data.Http
import com.opentune.data.ma.MusicAssistant
import java.io.File

/** Where Mixtape keeps what it saves: %APPDATA%\Mixtape on Windows, ~/.mixtape elsewhere. */
internal val appContext by lazy {
    val appData = System.getenv("APPDATA")
    android.content.Context(if (appData != null) File(appData, "Mixtape") else File(System.getProperty("user.home"), ".mixtape"))
}

/** Tests swap in a player that has no sound card. */
internal var playerFactory: () -> Player = { Player() }
internal val player by lazy { playerFactory() }

fun main(args: Array<String>) {
    if ("--self-check" in args) return selfCheck()
    MusicAssistant.init(appContext)
    // The tuning chat's answers, and what the new-music radio keeps out of its picks.
    com.opentune.data.reco.DiscoveryTaste.init(appContext)
    com.opentune.data.ma.MaDiscover.recentIds = { player.state.value.queue.takeLast(40).map { it.videoId }.toHashSet() }
    UiSettings.load()
    // Registers this computer as a player now, so the first song doesn't wait for the server to list it.
    com.opentune.data.ma.MaPlayback.warmUp()
    // The one network rule, as on the phone: only the Music Assistant server is ever contacted.
    Http.allowedHosts = { setOfNotNull(MusicAssistant.host()) }
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { Http.client })) }
            .build()
    }
    // What was playing last time comes back paused, and is written again every few seconds while it plays.
    Session.restoreInto(player)
    MediaKeys.start(player)
    Thread({ while (true) { Thread.sleep(4_000); Session.save(player.state.value) } }, "mixtape-session").apply { isDaemon = true; start() }
    application {
        Window(
            onCloseRequest = {
                Session.save(player.state.value)
                player.stop()
                MaPlaybackShutdown.release()
                exitApplication()
            },
            title = "Mixtape",
            icon = appIcon(),
            state = rememberWindowState(size = DpSize(1180.dp, 760.dp)),
        ) {
            window.minimumSize = java.awt.Dimension(820, 560)
            MixtapeApp()
        }
    }
}

internal object MaPlaybackShutdown {
    /** Stops the server streaming to this computer and closes the connection; the window doesn't wait more than a few seconds on it. */
    fun release() {
        val t = Thread({ runCatching { com.opentune.data.ma.MaPlayback.release() } }, "mixtape-release").apply { isDaemon = true; start() }
        t.join(4_000)
    }
}

/**
 * `Mixtape --self-check`: loads what the installed app needs (the token store, the HTTP client's
 * certificate check, the sound system) and exits non-zero if any is missing. For checking a packaged
 * build, where the trimmed Java runtime could be short of a module the tests' full one has.
 */
private fun selfCheck() {
    val checks = listOf(
        "Token store" to {
            val dir = java.nio.file.Files.createTempDirectory("mixtape-check").toFile()
            val store = com.opentune.data.ma.SecureStore(android.content.Context(dir))
            store.put("t", "secret-token")
            check(store.get("t") == "secret-token") { "round trip failed" }
            dir.deleteRecursively()
            "sealed and opened"
        },
        "HTTP client" to {
            Class.forName("javax.naming.ldap.LdapName")
            Http.client.toString()
            "ready"
        },
        "Sound" to { "${javax.sound.sampled.AudioSystem.getMixerInfo().size} outputs" },
        "Window toolkit" to { Class.forName("org.jetbrains.skiko.SkiaLayer"); "loaded" },
    )
    var failed = false
    for ((name, run) in checks) {
        val result = runCatching(run)
        println("$name: " + result.fold({ "ok, $it" }, { failed = true; "FAILED, $it" }))
    }
    kotlin.system.exitProcess(if (failed) 1 else 0)
}
