package com.opentune.desktop.mx

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser

/**
 * The keyboard's play/pause, next and previous keys (and a Steam Deck's, or a headset's), which Windows sends to
 * whichever program asks for them. Registered for the whole session, so they work while Mixtape is in the background.
 * If another program already holds a key, that key is left to it.
 */
internal object MediaKeys {
    private const val VK_MEDIA_NEXT_TRACK = 0xB0
    private const val VK_MEDIA_PREV_TRACK = 0xB1
    private const val VK_MEDIA_PLAY_PAUSE = 0xB3
    private const val MOD_NOREPEAT = 0x4000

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
                keys.forEach { (id, key) ->
                    if (!user32.RegisterHotKey(null, id, MOD_NOREPEAT, key.first)) System.err.println("Mixtape: media key 0x${key.first.toString(16)} is held by another program")
                }
                val msg = WinUser.MSG()
                while (user32.GetMessage(msg, null, 0, 0) > 0) {
                    if (msg.message == WinUser.WM_HOTKEY) keys[msg.wParam.toInt()]?.second?.let { act -> runCatching { act() } }
                }
            }.onFailure { System.err.println("Mixtape: media keys unavailable: ${it.message}") }
        }, "mixtape-media-keys").apply { isDaemon = true; start() }
    }
}
