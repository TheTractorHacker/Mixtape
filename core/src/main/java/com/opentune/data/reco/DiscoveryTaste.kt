package com.opentune.data.reco

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What the listener told the tuning chat: how much new music to mix in, genres and artists they love, and
 * artists to keep away from. Kept on the phone; it steers what plays on after a Music Assistant queue runs out.
 */
object DiscoveryTaste {
    @Serializable
    data class Profile(
        /** Percent of what plays on that should be new to the listener (not in their library). */
        val adventure: Int = 50,
        val genres: List<String> = emptyList(),
        val loved: List<String> = emptyList(),
        val avoid: List<String> = emptyList(),
        /** Whether the chat has been through its questions once. */
        val tuned: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private var prefs: SharedPreferences? = null
    private val _profile = MutableStateFlow(Profile())
    val profile: StateFlow<Profile> = _profile.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences("discovery_taste", Context.MODE_PRIVATE)
        prefs = p
        p.getString("profile", null)?.let { runCatching { json.decodeFromString<Profile>(it) }.getOrNull() }?.let { _profile.value = it }
    }

    fun update(change: (Profile) -> Profile) {
        val next = change(_profile.value).let { it.copy(adventure = it.adventure.coerceIn(0, 100)) }
        _profile.value = next
        prefs?.edit()?.putString("profile", json.encodeToString(next))?.apply()
    }

    fun reset() = update { Profile() }
}
