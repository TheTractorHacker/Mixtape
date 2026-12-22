package com.opentune.desktop.mx

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.reco.DiscoveryTaste
import com.opentune.data.reco.TunePicks
import kotlinx.coroutines.delay

/**
 * Tune your music, as on the phone: tap the artists you like (or switch to Artists to skip and tap those),
 * pick genres, and say how much new music to mix in. Every tap is saved at once and steers what plays on after the queue.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TunePage() {
    val profile by DiscoveryTaste.profile.collectAsState()
    var suggestions by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<TunePicks.Pick>?>(null) }
    var avoiding by remember { mutableStateOf(false) }
    var libraryGenres by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) { libraryGenres = TunePicks.genres() }
    // What was chosen earlier is read once, so a choice never moves or vanishes as it's clicked.
    val genres = remember(libraryGenres) { libraryGenres?.let { TunePicks.withChosenGenres(it, DiscoveryTaste.profile.value.genres) } }
    LaunchedEffect(Unit) { suggestions = runCatching { TunePicks.artists() }.getOrDefault(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(400)
        found = runCatching { TunePicks.search(query.trim()) }.getOrDefault(emptyList())
    }
    val shown = found ?: suggestions?.let { TunePicks.withChosen(it, profile.loved + profile.avoid) }

    Text("Tune your music", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Text("What plays on after your queue brings in new music from your Music Assistant providers. Pick what you like. Your choices are saved as you click.", fontSize = 14.sp, color = dim)

    Text("How much new music?", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val current = TunePicks.adventureLabel(profile.adventure)
        TunePicks.ADVENTURE.forEach { (label, percent) -> CheckPill(label, current == label) { DiscoveryTaste.update { it.copy(adventure = percent, tuned = true) } } }
    }

    Text("Pick your genres", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    if (genres == null) Text("Finding genres…", color = dim)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        genres.forEach { g ->
            CheckPill(g, profile.genres.any { it.equals(g, true) }) { DiscoveryTaste.update { p -> p.copy(genres = TunePicks.toggle(p.genres, g), tuned = true) } }
        }
    }

    Text("Pick artists", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { CheckPill("I like", !avoiding) { avoiding = false }; CheckPill("Artists to skip", avoiding) { avoiding = true } }
    Text(if (avoiding) "Click artists to skip. Mixtape won't choose them when it keeps the music going after your songs. You can still play them yourself." else "Click the artists you like. The more you pick, the better it gets.", fontSize = 13.sp, color = dim)
    OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), placeholder = { Text("Search for an artist") })
    when {
        shown == null -> Text("Finding artists…", color = dim)
        shown.isEmpty() -> Text(if (query.isBlank()) "No artists found." else "No artists match that.", color = dim)
        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            shown.forEach { pick ->
                val liked = profile.loved.any { it.equals(pick.name, true) }
                val avoided = profile.avoid.any { it.equals(pick.name, true) }
                val ring = when { liked -> MaterialTheme.colorScheme.primary; avoided -> MaterialTheme.colorScheme.error; else -> Color.Transparent }
                Column(
                    Modifier.width(112.dp).clip(RoundedCornerShape(12.dp)).clickable {
                        DiscoveryTaste.update { p ->
                            if (avoiding) p.copy(avoid = TunePicks.toggle(p.avoid, pick.name), loved = p.loved.filterNot { it.equals(pick.name, true) }, tuned = true)
                            else p.copy(loved = TunePicks.toggle(p.loved, pick.name), avoid = p.avoid.filterNot { it.equals(pick.name, true) }, tuned = true)
                        }
                    },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                        Cover(pick.image, 256, Modifier.size(88.dp).border(BorderStroke(3.dp, ring), CircleShape), CircleShape)
                        if (liked || avoided) Box(Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(ring), contentAlignment = Alignment.Center) {
                            Icon(if (liked) Icons.Rounded.Check else Icons.Rounded.Block, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(pick.name, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** A choice that shows it is chosen with a check mark as well as its fill. */
@Composable
private fun CheckPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val on = MaterialTheme.colorScheme.onSurface
    val ink = if (selected) MaterialTheme.colorScheme.background else dim
    Row(
        Modifier.heightIn(min = 36.dp).clip(CircleShape).background(if (selected) on else Color.Transparent)
            .border(BorderStroke(1.dp, if (selected) on else dim), CircleShape)
            .selectable(selected = selected, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) Icon(Icons.Rounded.Check, null, tint = ink, modifier = Modifier.size(16.dp))
        Text(label, fontSize = 14.sp, color = ink, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
    }
}
