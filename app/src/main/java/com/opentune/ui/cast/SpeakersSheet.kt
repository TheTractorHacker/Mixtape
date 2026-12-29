package com.opentune.ui.cast

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.MaSpeakers
import com.opentune.data.model.Song
import com.opentune.ui.components.FloatingCard
import com.opentune.ui.components.SheetButton
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import kotlinx.coroutines.launch

/**
 * Plays what's playing on other Music Assistant players: speakers, Home Assistant media players, groups.
 * Pick one to move the music there, or several to play it on all of them at once (they're grouped so
 * they stay in sync, which is the broadcast). The phone goes quiet; Music Assistant carries on without it.
 */
@Composable
fun SpeakersSheet(
    songs: List<Song>,
    startIndex: Int,
    positionMs: () -> Long,
    onDismiss: () -> Unit,
    /** Called once the speakers have the music, with the one that leads and the names, so this phone can stop playing it and become the remote. */
    onSent: (leaderId: String, names: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var speakers by remember { mutableStateOf<List<MaSpeakers.Speaker>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    LaunchedEffect(Unit) {
        // Read again as players come, go or change (the first value is the one that reads at once).
        com.opentune.data.ma.MaEvents.players.collect {
            runCatching { MaSpeakers.list() }
                .onSuccess { speakers = it; error = null }
                .onFailure { if (speakers == null) { error = it.message ?: "Couldn't reach Music Assistant"; speakers = emptyList() } }
            kotlinx.coroutines.delay(1_000)
        }
    }
    val sendable = songs.drop(startIndex).any { it.videoId.startsWith("ma:") }
    FloatingCard(onDismiss = onDismiss, title = "Play on speakers", icon = Icons.Rounded.SpeakerGroup) {
        Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Pick a speaker to move the music there, or several to play it on all of them together.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            if (!sendable) {
                Text("This song isn't from Music Assistant, so it can't be sent to a speaker.", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            val list = speakers
            when {
                list == null -> Text("Looking for speakers…", modifier = Modifier.padding(16.dp))
                list.isEmpty() -> Text(error ?: "Music Assistant has no other players. To see a TV or Chromecast here, turn on its provider (Google Cast, DLNA or Home Assistant) in Music Assistant under Settings, Providers.", modifier = Modifier.padding(16.dp))
                else -> Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    list.forEach { s ->
                        val on = s.id in picked
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { if (on) picked.remove(s.id) else picked.add(s.id) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (s.isGroup) Icons.Rounded.SpeakerGroup else Icons.Rounded.Speaker, null, Modifier.size(24.dp))
                            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                                Text(s.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    when (s.state) { "playing" -> "Playing"; "paused" -> "Paused"; else -> "Idle" },
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Checkbox(on, { if (it) picked.add(s.id) else picked.remove(s.id) })
                        }
                    }
                }
            }
            if (list != null && error != null && list.isNotEmpty()) Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            SheetButton(
                text = when (picked.size) { 0 -> "Pick a speaker"; 1 -> "Play on 1 speaker"; else -> "Play on ${picked.size} speakers together" },
                loading = busy,
                enabled = !busy && picked.isNotEmpty() && sendable,
                onClick = {
                    busy = true; error = null
                    val position = positionMs()
                    val ids = picked.toList()
                    val names = speakers.orEmpty().filter { it.id in ids }.joinToString(" + ") { it.name }
                    scope.launch {
                        runCatching { MaSpeakers.playOn(ids, songs, startIndex, position) }
                            .onSuccess { onSent(ids.first(), names); onDismiss() }
                            .onFailure { error = it.message ?: "Couldn't start playback on the speaker" }
                        busy = false
                    }
                },
            )
        }
    }
}
