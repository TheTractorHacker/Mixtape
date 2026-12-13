package com.opentune.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.reco.DiscoveryTaste
import com.opentune.data.reco.TunePicks
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.SheetButton
import com.opentune.ui.theme.Text
import kotlinx.coroutines.delay

/**
 * Tune your music, like YouTube Music's artist picker: tap the artists you like (or switch to Avoid and tap the
 * ones you don't), pick genres, and say how much new music to mix in. Every tap is saved at once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuneScreen(onDismiss: () -> Unit) {
    val profile by DiscoveryTaste.profile.collectAsState()
    var suggestions by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var avoiding by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { suggestions = runCatching { TunePicks.artists() }.getOrDefault(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(400)
        found = runCatching { TunePicks.search(query.trim()) }.getOrDefault(emptyList())
    }
    val shown = found ?: suggestions?.let { TunePicks.withChosen(it, profile.loved + profile.avoid) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyVerticalGrid(
                GridCells.Fixed(3),
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 40.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close") }
                        Text("Tune your music", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        SheetButton("Done", onClick = onDismiss, closes = true)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("How much new music?", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val current = TunePicks.adventureLabel(profile.adventure)
                            TunePicks.ADVENTURE.forEach { (label, percent) ->
                                FilterChip(current == label, { DiscoveryTaste.update { it.copy(adventure = percent, tuned = true) } }, label = { Text(label) })
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pick your genres", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TunePicks.GENRES.forEach { g ->
                                val on = profile.genres.any { it.equals(g, true) }
                                FilterChip(on, { DiscoveryTaste.update { p -> p.copy(genres = TunePicks.toggle(p.genres, g), tuned = true) } }, label = { Text(g) })
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pick artists", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!avoiding, { avoiding = false }, label = { Text("I like") })
                            FilterChip(avoiding, { avoiding = true }, label = { Text("Keep away") })
                        }
                        Text(
                            if (avoiding) "Tap artists you never want to hear." else "Tap the artists you like. The more you pick, the better it gets.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search for an artist") },
                        )
                    }
                }
                if (shown == null) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("Finding artists…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(if (query.isBlank()) "No artists found. Is Music Assistant connected?" else "No artists match that.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    items(shown, key = { it.name.lowercase() }) { pick ->
                        val liked = profile.loved.any { it.equals(pick.name, true) }
                        val avoided = profile.avoid.any { it.equals(pick.name, true) }
                        ArtistBubble(pick, liked, avoided) {
                            DiscoveryTaste.update { p ->
                                if (avoiding) p.copy(avoid = TunePicks.toggle(p.avoid, pick.name), loved = p.loved.filterNot { it.equals(pick.name, true) }, tuned = true)
                                else p.copy(loved = TunePicks.toggle(p.loved, pick.name), avoid = p.avoid.filterNot { it.equals(pick.name, true) }, tuned = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistBubble(pick: TunePicks.Pick, liked: Boolean, avoided: Boolean, onClick: () -> Unit) {
    val ring = when { liked -> MaterialTheme.colorScheme.primary; avoided -> MaterialTheme.colorScheme.error; else -> Color.Transparent }
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(0.9f).aspectRatio(1f), contentAlignment = Alignment.Center) {
            Artwork(
                MusicAssistant.resolveCover(pick.image, 256),
                Modifier.fillMaxSize().padding(4.dp).border(BorderStroke(3.dp, ring), CircleShape).padding(4.dp).clip(CircleShape),
                shape = CircleShape, placeholder = Icons.Rounded.Person,
            )
            if (liked || avoided) {
                Surface(shape = CircleShape, color = ring, modifier = Modifier.align(Alignment.BottomEnd).size(26.dp)) {
                    Icon(if (liked) Icons.Rounded.Check else Icons.Rounded.Block, null, tint = Color.White, modifier = Modifier.padding(4.dp))
                }
            }
        }
        Text(pick.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

