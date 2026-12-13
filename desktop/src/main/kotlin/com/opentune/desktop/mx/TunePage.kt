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
 * Tune your music, as on the phone: tap the artists you like (or switch to Keep away and tap the ones you don't),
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
    LaunchedEffect(Unit) { suggestions = runCatching { TunePicks.artists() }.getOrDefault(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = null; return@LaunchedEffect }
        delay(400)
        found = runCatching { TunePicks.search(query.trim()) }.getOrDefault(emptyList())
    }
    val shown = found ?: suggestions?.let { TunePicks.withChosen(it, profile.loved + profile.avoid) }

    Text("Tune your music", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Text("What plays on after your queue brings in new music from your Music Assistant providers. Pick what you like.", fontSize = 14.sp, color = dim)

    Text("How much new music?", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val current = TunePicks.adventureLabel(profile.adventure)
        TunePicks.ADVENTURE.forEach { (label, percent) -> Pill(label, current == label) { DiscoveryTaste.update { it.copy(adventure = percent, tuned = true) } } }
    }

    Text("Pick your genres", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TunePicks.GENRES.forEach { g ->
            Pill(g, profile.genres.any { it.equals(g, true) }) { DiscoveryTaste.update { p -> p.copy(genres = TunePicks.toggle(p.genres, g), tuned = true) } }
        }
    }

    Text("Pick artists", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill("I like", !avoiding) { avoiding = false }; Pill("Keep away", avoiding) { avoiding = true } }
    Text(if (avoiding) "Click artists you never want to hear." else "Click the artists you like. The more you pick, the better it gets.", fontSize = 13.sp, color = dim)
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
