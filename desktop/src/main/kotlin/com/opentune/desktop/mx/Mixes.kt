package com.opentune.desktop.mx

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.Song
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * A mix: a queue the app builds on the spot from your own Music Assistant library, one tap to play.
 * Nothing is sent anywhere; the picks come from favourites, what you've played and what's new.
 */
internal class Mix(val title: String, val blurb: String, val from: Color, val to: Color, val load: suspend () -> List<Song>)

internal fun mixes(): List<Mix> = listOf(
    Mix("Your Mix", "Liked songs and what you play most", Color(0xFFFF2D55), Color(0xFF5E17EB)) {
        (MusicAssistant.tracks(favorite = true, orderBy = "random", limit = 40) + MusicAssistant.tracks(orderBy = "play_count_desc", limit = 15))
            .distinctBy { it.videoId }.shuffled()
    },
    Mix("On Repeat", "What you've had on lately", Color(0xFFF12711), Color(0xFFF5AF19)) {
        MusicAssistant.recentlyPlayed(50).distinctBy { it.videoId }.shuffled()
    },
    Mix("Rediscover", "Liked songs you haven't played in a while", Color(0xFF134E5E), Color(0xFF71B280)) {
        MusicAssistant.tracks(favorite = true, orderBy = "last_played", limit = 40)
    },
    Mix("Fresh", "New in your library", Color(0xFF0072FF), Color(0xFF00C6FF)) { MusicAssistant.recentlyAdded(40) },
    Mix("Surprise me", "Anything, shuffled", Color(0xFF642B73), Color(0xFFC6426E)) { MusicAssistant.randomTracks(40) },
)

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Late night"
}

/** The top of Home: a greeting, a way back into what was playing, and mixes that start with one click. */
@Composable
internal fun Front() {
    val st by player.state.collectAsState()
    val built by produceState<List<Pair<Mix, List<Song>>>?>(null) {
        value = withContext(Dispatchers.IO) {
            coroutineScope {
                mixes().map { m -> async { m to runCatching { m.load() }.getOrDefault(emptyList()) } }.map { it.await() }.filter { it.second.isNotEmpty() }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(greeting(), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        // Only when something is queued but not playing: while it plays, the top bar already says so.
        val now = st.current
        if (now != null && !st.playing) ResumeCard(now, st)
        val tiles = built
        if (tiles == null) MixGrid(null) else if (tiles.isNotEmpty()) MixGrid(tiles)
    }
}

@Composable
private fun ResumeCard(song: Song, st: Player.State) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = 0.08f)).clickable { player.toggle() }.padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(song.thumbnailUrl, 128, Modifier.size(56.dp), RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (st.positionMs > 3_000) "Pick up where you left off" else "Up next", fontSize = 12.sp, color = dim)
            Text(song.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist + if (st.positionMs > 3_000) "  ·  ${clock(st.positionMs)}" else "", fontSize = 13.sp, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(42.dp).clip(CircleShape).background(ink), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, "Resume", tint = MaterialTheme.colorScheme.background, modifier = Modifier.size(26.dp))
        }
    }
}

private const val TILE_MIN = 176
private val GAP = 12.dp

/** The mixes in even rows; null draws quiet placeholders of the same size while they load. */
@Composable
private fun MixGrid(tiles: List<Pair<Mix, List<Song>>>?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = ((maxWidth + GAP) / (TILE_MIN.dp + GAP)).toInt().coerceIn(2, 5)
        val count = tiles?.size ?: 5
        // Rows come out even (5 tiles at 3 across make 3 + 2, never 4 + 1).
        val perRow = if (count <= cols) count else { val rows = (count + cols - 1) / cols; (count + rows - 1) / rows }
        Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
            (0 until count).chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    row.forEach { i -> if (tiles == null) Placeholder(Modifier.weight(1f)) else MixTile(tiles[i].first, tiles[i].second, Modifier.weight(1f)) }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun Placeholder(modifier: Modifier) = Box(modifier.height(TILE_HEIGHT).clip(RoundedCornerShape(18.dp)).background(ink.copy(alpha = 0.06f)))

private val TILE_HEIGHT = 140.dp

@Composable
private fun MixTile(mix: Mix, songs: List<Song>, modifier: Modifier) {
    val covers = songs.mapNotNull { it.thumbnailUrl }.distinct().take(3)
    Box(
        modifier.height(TILE_HEIGHT).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(mix.from, mix.to)))
            .clickable { player.playQueue(songs, 0) }.padding(14.dp),
    ) {
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            Text(mix.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(mix.blurb, color = Color.White.copy(alpha = 0.82f), fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.BottomStart).size(38.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, "Play ${mix.title}", tint = Color(0xFF111113), modifier = Modifier.size(24.dp))
        }
        // The covers it holds, fanned out behind one another, so a tile looks like the music in it.
        Box(Modifier.align(Alignment.BottomEnd).width((44 + 18 * (covers.size - 1).coerceAtLeast(0)).dp).height(44.dp)) {
            covers.forEachIndexed { i, url ->
                Cover(url, 96, Modifier.size(44.dp).offset(x = (18 * (covers.size - 1 - i)).dp), RoundedCornerShape(8.dp))
            }
        }
    }
}
