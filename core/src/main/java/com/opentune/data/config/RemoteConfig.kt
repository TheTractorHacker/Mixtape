package com.opentune.data.config

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RemoteSection(val id: String, val enabled: Boolean = true, val title: String = "")
data class RemoteBanner(val id: String, val title: String, val body: String, val action: String, val url: String, val platforms: Set<String>)
data class RemotePlaylist(val id: String, val title: String, val browseId: String, val artwork: String?)
data class RemoteSource(val id: String, val name: String, val url: String, val enabled: Boolean)
data class AppConfig(
    val revision: Long = 0, val expiresAt: Long = Long.MAX_VALUE,
    val sections: List<RemoteSection> = listOf("speed-dial", "quick-picks", "mixes", "spotify-mixes", "featured-playlists", "recommendations").map { RemoteSection(it) },
    val banners: List<RemoteBanner> = emptyList(), val playlists: List<RemotePlaylist> = emptyList(),
    val sources: List<RemoteSource>? = null,
    val github: String = "https://github.com/TheTractorHacker/Mixtape", val discord: String = "",
    val web: String = "", val tv: String = "",
    val timeoutMs: Long = 8000, val retries: Int = 2, val communityPrompts: Boolean = false,
) {
    fun title(id: String, fallback: String) = sections.firstOrNull { it.id == id }?.title?.ifBlank { fallback } ?: fallback
}

/** Local defaults only. Nothing is fetched from any server; the type is kept so the UI keeps compiling. */
object RemoteConfig {
    private val mutable = MutableStateFlow(AppConfig())
    val state = mutable.asStateFlow()
    val current: AppConfig get() = mutable.value
    fun init(context: Context) {}
    suspend fun refresh(force: Boolean = false): Boolean = false
}
