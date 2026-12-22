package com.opentune.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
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
import com.opentune.ui.theme.Text
import kotlinx.coroutines.delay

/**
 * Tune your music, like YouTube Music's artist picker: a big grid of artists up front, tap the ones you like,
 * the Done button shows how many you've picked. Genres and the new-music dial sit under the grid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuneScreen(onDismiss: () -> Unit) {
    val profile by DiscoveryTaste.profile.collectAsState()
    var suggestions by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var avoiding by remember { mutableStateOf(false) }
    var libraryGenres by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(Unit) { libraryGenres = TunePicks.genres() }

    LaunchedEffect(Unit) { suggestions = runCatching { TunePicks.artists() }.getOrDefault(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(400)
        found = runCatching { TunePicks.search(query.trim()) }.getOrDefault(emptyList())
    }
    val shown = found ?: suggestions?.let { TunePicks.withChosen(it, profile.loved + profile.avoid) }
    // What was chosen earlier is read once, so a chip never moves or vanishes as it's tapped.
    val genres = remember(libraryGenres) { libraryGenres?.let { TunePicks.withChosenGenres(it, DiscoveryTaste.profile.value.genres) } }
    val picked = TunePicks.pickCount(profile)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog's own window: dark clock and icons on a light page, light ones on a dark page.
        val view = androidx.compose.ui.platform.LocalView.current
        val lightPage = MaterialTheme.colorScheme.background.luminance() > 0.5f
        LaunchedEffect(view, lightPage) {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { window ->
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = lightPage
                    isAppearanceLightNavigationBars = lightPage
                }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close") }
                    Box(Modifier.weight(1f))
                    PickChip("Artists to skip", avoiding) { avoiding = !avoiding }
                }
                // Heading and search scroll with the grid: held above it, large text in
                // landscape left no room for the artists.
                LazyVerticalGrid(
                    GridCells.Adaptive(104.dp),
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                if (avoiding) "Tap artists to skip" else "Choose artists you like",
                                style = MaterialTheme.typography.headlineMedium,
                            )
                            Text(
                                if (avoiding) "Mixtape won't choose them when it keeps the music going after your songs. You can still search for them and play them."
                                else "Pick a few. When Mixtape keeps the music going after your songs, it will lean toward them.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                        OutlinedTextField(
                            query, { query = it }, singleLine = true, shape = CircleShape,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search for an artist") },
                        )
                    }
                        if (shown == null) {
                            item(span = { GridItemSpan(maxLineSpan) }) { Text("Finding artists…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        } else if (shown.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(if (query.isBlank()) "No artists found. Is Music Assistant connected?" else "No artists match that.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            items(shown, key = { "artist:" + it.name.lowercase() }) { pick ->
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
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Genres", style = MaterialTheme.typography.titleMedium)
                                if (genres == null) Text("Finding genres…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    genres.forEach { g ->
                                        PickChip(g, profile.genres.any { it.equals(g, true) }) {
                                            DiscoveryTaste.update { p -> p.copy(genres = TunePicks.toggle(p.genres, g), tuned = true) }
                                        }
                                    }
                                }
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("How much new music?", style = MaterialTheme.typography.titleMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    val current = TunePicks.adventureLabel(profile.adventure)
                                    TunePicks.ADVENTURE.forEach { (label, percent) ->
                                        PickChip(label, current == label) { DiscoveryTaste.update { it.copy(adventure = percent, tuned = true) } }
                                    }
                                }
                            }
                        }
                }
                Button(
                    onClick = {
                        onDismiss()
                        com.opentune.data.Pills.info("Your music choices are saved")
                    },
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 8.dp).heightIn(min = 56.dp),
                ) {
                    Text(if (picked == 0) "Done" else com.opentune.i18n.Tr.f("Done · {0} picked", picked))
                }
            }
        }
    }
}

/** A choice that shows it is chosen with a check mark, not by colour alone. */
@Composable
private fun PickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected, onClick, label = { Text(label) }, modifier = Modifier.heightIn(min = 40.dp),
        leadingIcon = if (selected) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null,
    )
}

@Composable
private fun ArtistBubble(pick: TunePicks.Pick, liked: Boolean, avoided: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(if (liked || avoided) 0.94f else 1f, label = "pick")
    val tint = when { liked -> MaterialTheme.colorScheme.primary; avoided -> MaterialTheme.colorScheme.error; else -> Color.Transparent }
    Column(
        Modifier.scale(scale).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Artwork(
                MusicAssistant.resolveCover(pick.image, 320),
                Modifier.fillMaxSize().clip(CircleShape).then(if (liked || avoided) Modifier.border(BorderStroke(3.dp, tint), CircleShape) else Modifier),
                shape = CircleShape, placeholder = Icons.Rounded.Person,
            )
            if (liked || avoided) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(tint.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Icon(if (liked) Icons.Rounded.Check else Icons.Rounded.Block, null, tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
        }
        Text(pick.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
