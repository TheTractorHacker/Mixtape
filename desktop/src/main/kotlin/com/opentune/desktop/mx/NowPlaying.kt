package com.opentune.desktop.mx

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.BrowseType
import com.opentune.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class LyricLine(val atMs: Long, val text: String)

internal fun parseLrc(lrc: String): List<Pair<Long, String>> {
    val stamp = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")
    return lrc.lines().flatMap { line ->
        val times = stamp.findAll(line).toList()
        val text = line.replace(stamp, "").trim()
        times.map { m ->
            val frac = m.groupValues[3]
            val ms = m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + (if (frac.isEmpty()) 0L else (frac.padEnd(3, '0').take(3)).toLong())
            ms to text
        }
    }.sortedBy { it.first }
}

/**
 * The full-window player. With lyrics: the cover and controls on the left, the lyrics following the song on the
 * right. Without them (or while they load) the player is centred at a comfortable width, not half empty.
 */
@Composable
internal fun NowPlaying(st: Player.State, onClose: () -> Unit, onOpen: (Page) -> Unit) {
    val song = st.current ?: return
    val lyrics by produceState<Pair<String?, String?>?>(null, song.videoId) {
        value = null
        value = withContext(Dispatchers.IO) { MusicAssistant.lyrics(song.videoId) }
    }
    val has = !lyrics?.first.isNullOrBlank() || !lyrics?.second.isNullOrBlank()
    if (has) {
        Row(Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 22.dp, bottom = 22.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            PlayerColumn(song, st, onClose, onOpen, Modifier.weight(0.9f).fillMaxHeight())
            LyricsColumn(lyrics, st, Modifier.weight(1.1f).fillMaxHeight())
        }
    } else {
        Box(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 22.dp), contentAlignment = Alignment.Center) {
            PlayerColumn(song, st, onClose, onOpen, Modifier.widthIn(max = 520.dp).fillMaxHeight())
        }
    }
}

@Composable
private fun PlayerColumn(song: Song, st: Player.State, onClose: () -> Unit, onOpen: (Page) -> Unit, modifier: Modifier) {
    val likes by Likes.ids.collectAsState()
    val liked = song.videoId in likes
    val info by produceState<MusicAssistant.AudioInfo?>(null, song.videoId) { value = withContext(Dispatchers.IO) { runCatching { MusicAssistant.audioInfo(song.videoId) }.getOrNull() } }
    val on = MaterialTheme.colorScheme.onSurface
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth()) {
            IconButton(onClose, Modifier.align(Alignment.CenterStart)) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = on, modifier = Modifier.size(30.dp)) }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PLAYING FROM", fontSize = 11.sp, color = dim, letterSpacing = 1.sp)
                Text(if (st.queue.size > 1) "Up next" else "Music Assistant", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Cover(song.thumbnailUrl, 1024, Modifier.fillMaxHeight().aspectRatio(1f).widthIn(max = 460.dp), RoundedCornerShape(26.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(song.title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ Likes.toggle(song) }) { Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = if (liked) MaterialTheme.colorScheme.primary else on) }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }, Modifier.clip(CircleShape)) { Icon(Icons.Rounded.MoreHoriz, "More", tint = on) }
                DropdownMenu(menu, { menu = false }) {
                    song.albumId?.let { id -> DropdownMenuItem({ Text("Go to album") }, { menu = false; onOpen(Page.Detail(id, BrowseType.ALBUM, song.albumName ?: "Album")) }) }
                    song.artistId?.let { id -> DropdownMenuItem({ Text("Go to artist") }, { menu = false; onOpen(Page.Detail(id, BrowseType.ARTIST, song.artist.substringBefore(", "))) }) }
                    DropdownMenuItem({ Text(if (liked) "Remove from liked songs" else "Add to liked songs") }, { menu = false; Likes.toggle(song) })
                }
            }
        }
        Column {
            var drag by remember { mutableStateOf<Float?>(null) }
            ThinSlider(
                value = drag ?: if (st.durationMs > 0) (st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f) else 0f,
                onChange = { drag = it },
                onFinish = { drag?.let { player.seekTo((it * st.durationMs).toLong()) }; drag = null },
                enabled = st.durationMs > 0, modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(st.positionMs), fontSize = 12.sp, color = dim)
                val quality = info?.let { i -> listOfNotNull(i.codec, i.kbps?.let { "$it kbps" } ?: i.sampleRate?.let { "${it / 1000} kHz" }).joinToString(" ") }
                Text(listOfNotNull(quality?.takeIf { it.isNotBlank() }, "Music Assistant").joinToString(" · "), fontSize = 12.sp, color = dim, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                Text("-" + clock(st.durationMs - st.positionMs), fontSize = 12.sp, color = dim)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ player.previous() }, Modifier.size(64.dp)) { Icon(Icons.Rounded.FastRewind, "Previous", tint = on, modifier = Modifier.size(44.dp)) }
            Spacer(Modifier.size(18.dp))
            Box(Modifier.size(64.dp).clip(CircleShape).clickable { player.toggle() }, contentAlignment = Alignment.Center) {
                if (st.loading) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = on)
                else Icon(if (st.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (st.playing) "Pause" else "Play", tint = on, modifier = Modifier.size(56.dp))
            }
            Spacer(Modifier.size(18.dp))
            IconButton({ player.next() }, Modifier.size(64.dp), enabled = st.index + 1 < st.queue.size || st.repeat == Repeat.ALL) { Icon(Icons.Rounded.FastForward, "Next", tint = on, modifier = Modifier.size(44.dp)) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.VolumeUp, null, tint = dim, modifier = Modifier.size(18.dp))
            ThinSlider(st.volume, { player.setVolume(it) }, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
            SleepButton(st)
        }
    }
}

@Composable
private fun SleepButton(st: Player.State) {
    var menu by remember { mutableStateOf(false) }
    val active = st.sleepAt != 0L
    Box {
        IconButton({ menu = true }) { Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        DropdownMenu(menu, { menu = false }) {
            listOf(15, 30, 45, 60).forEach { m -> DropdownMenuItem({ Text("In $m minutes") }, { menu = false; player.setSleep(m) }) }
            DropdownMenuItem({ Text("At the end of this song") }, { menu = false; player.setSleep(null, atEndOfSong = true) })
            if (active) DropdownMenuItem({ Text("Turn off the timer") }, { menu = false; player.setSleep(null) })
        }
    }
}

@Composable
private fun LyricsColumn(lyrics: Pair<String?, String?>?, st: Player.State, modifier: Modifier) {
    Column(modifier.padding(top = 48.dp)) {
        run {
            val synced = remember(lyrics) { lyrics?.second?.takeIf { it.isNotBlank() }?.let(::parseLrc)?.map { LyricLine(it.first, it.second) } }
            when {
                synced != null && synced.isNotEmpty() -> {
                    val active = synced.indexOfLast { it.atMs <= st.positionMs }.coerceAtLeast(0)
                    val state = rememberLazyListState()
                    LaunchedEffect(active) { state.animateScrollToItem((active - 4).coerceAtLeast(0)) }
                    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 12.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        itemsIndexed(synced) { i, line ->
                            val here = i == active
                            Text(
                                line.text.ifBlank { "♪" }, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp,
                                color = if (here) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = if (i < active) 0.38f else 0.45f),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { player.seekTo(line.atMs) },
                            )
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
                    item { Text(lyrics?.first.orEmpty(), fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)) }
                }
            }
        }
    }
}
