package com.opentune.ui.cast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.MaRemote
import com.opentune.data.model.Song
import com.opentune.ui.components.FloatingCard
import com.opentune.ui.components.SheetButton
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import kotlinx.coroutines.launch

/**
 * The phone as the remote for the speaker the music was sent to: what's playing there, play/pause, skip,
 * seek and volume. The music no longer plays on the phone; "Play on this phone" brings the queue back.
 */
@Composable
fun RemoteSheet(onDismiss: () -> Unit, onPlayHere: (songs: List<Song>, index: Int, positionMs: Long) -> Unit) {
    val now by MaRemote.now.collectAsState()
    val scope = rememberCoroutineScope()
    val n = now
    FloatingCard(onDismiss = onDismiss, title = n?.let { "Playing on ${it.name}" + if (it.others.isNotEmpty()) " + ${it.others.size}" else "" } ?: "Speaker", icon = Icons.Rounded.SpeakerGroup) {
        if (n == null) {
            Text("Not controlling a speaker.", modifier = Modifier.padding(16.dp))
            return@FloatingCard
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(n.title.ifBlank { if (n.state == "idle") "Nothing playing" else "Loading…" }, style = MaterialTheme.typography.titleLarge)
            if (n.artist.isNotBlank()) Text(n.artist, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // The seek bar follows the speaker; while a finger is on it, it shows the finger.
            var dragging by remember { mutableStateOf(false) }
            var drag by remember { mutableFloatStateOf(0f) }
            val duration = n.durationMs.coerceAtLeast(1L)
            Slider(
                value = if (dragging) drag else (n.elapsedMs.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragging = true; drag = it },
                onValueChangeFinished = { dragging = false; scope.launch { runCatching { MaRemote.seek((drag * duration).toLong()) } } },
                enabled = n.durationMs > 0,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clock(if (dragging) (drag * duration).toLong() else n.elapsedMs), style = MaterialTheme.typography.bodySmall)
                Text(clock(n.durationMs), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ scope.launch { runCatching { MaRemote.previous() } } }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(32.dp)) }
                IconButton({ scope.launch { runCatching { MaRemote.playPause() } } }, Modifier.size(64.dp)) {
                    Icon(if (n.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (n.playing) "Pause" else "Play", Modifier.size(44.dp))
                }
                IconButton({ scope.launch { runCatching { MaRemote.next() } } }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(32.dp)) }
            }
            n.volume?.let { volume ->
                var level by remember(volume) { mutableFloatStateOf(volume.toFloat()) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VolumeUp, "Volume", Modifier.size(24.dp))
                    Slider(
                        value = level, onValueChange = { level = it },
                        onValueChangeFinished = { scope.launch { runCatching { MaRemote.setVolume(level.toInt()) } } },
                        valueRange = 0f..100f, modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                }
            }
            SheetButton("Play on this phone", onClick = {
                scope.launch {
                    val q = runCatching { MaRemote.queueForPhone() }.getOrNull()
                    if (q != null) {
                        MaRemote.pauseSpeaker()
                        MaRemote.stop()
                        onPlayHere(q.first, q.second, q.third)
                        onDismiss()
                    }
                }
            })
            SheetButton("Stop controlling", onClick = { MaRemote.stop(); onDismiss() }, closes = true)
        }
    }
}

private fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
