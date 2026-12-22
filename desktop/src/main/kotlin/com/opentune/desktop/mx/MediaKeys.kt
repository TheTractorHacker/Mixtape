package com.opentune.desktop.mx

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser

/**
 * The keyboard's play/pause, next and previous keys (and a Steam Deck's, or a headset's), which Windows sends to
 * whichever program asks for them. Registered for the whole session, so they work while Mixtape is in the background.
 * A key another program holds (a browser playing a video takes them while it plays) is asked for again every few
 * seconds, so it comes to Mixtape once that program lets go.
 */
internal object MediaKeys {
    private const val VK_MEDIA_NEXT_TRACK = 0xB0
    private const val VK_MEDIA_PREV_TRACK = 0xB1
    private const val VK_MEDIA_PLAY_PAUSE = 0xB3
    private const val MOD_NOREPEAT = 0x4000
    private const val PM_REMOVE = 0x0001
    private const val RETRY_MS = 5_000L

    fun start(player: Player) {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        Thread({
            runCatching {
                val user32 = User32.INSTANCE
                val keys = mapOf(
                    1 to (VK_MEDIA_PLAY_PAUSE to { player.toggle() }),
                    2 to (VK_MEDIA_NEXT_TRACK to { player.next() }),
                    3 to (VK_MEDIA_PREV_TRACK to { player.previous() }),
                )
                // Hot keys belong to the thread that registers them: registering, retrying and reading all happen here.
                val held = keys.keys.toMutableSet()
                val warned = HashSet<Int>()
                var lastTry = 0L
                val msg = WinUser.MSG()
                while (true) {
                    val now = System.currentTimeMillis()
                    if (held.isNotEmpty() && now - lastTry >= RETRY_MS) {
                        lastTry = now
                        held.toList().forEach { id ->
                            val vk = keys.getValue(id).first
                            if (user32.RegisterHotKey(null, id, MOD_NOREPEAT, vk)) {
                                held.remove(id)
                                if (id in warned) System.err.println("Mixtape: media key 0x${vk.toString(16)} is Mixtape's now")
                            } else if (warned.add(id)) System.err.println("Mixtape: media key 0x${vk.toString(16)} is held by another program; asking again every few seconds")
                        }
                    }
                    while (user32.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
                        if (msg.message == WinUser.WM_HOTKEY) keys[msg.wParam.toInt()]?.second?.let { act -> runCatching { act() } }
                    }
                    Thread.sleep(30)
                }
            }.onFailure { System.err.println("Mixtape: media keys unavailable: ${it.message}") }
        }, "mixtape-media-keys").apply { isDaemon = true; start() }
    }
}
