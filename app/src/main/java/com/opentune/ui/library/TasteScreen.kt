package com.opentune.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.opentune.data.history.History
import com.opentune.data.history.TasteReport
import com.opentune.data.library.LibraryStore
import com.opentune.ui.components.PageHeader
import com.opentune.ui.theme.Text
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * What the phone has learned from your listening, with the reasons: how much history there is and where it came
 * from, which songs and artists rank highest and why, and when you listen. Home's Speed dial and mixes go by
 * exactly these numbers. It is all worked out here, on the phone, from the history stored on it.
 */
@Composable
fun TasteScreen(contentPadding: PaddingValues, onBack: () -> Unit) {
    val records by History.records.collectAsState()
    val hearted by LibraryStore.liked.collectAsState()
    val report = remember(records, hearted) { TasteReport.build(records, hearted.mapTo(HashSet()) { it.videoId }) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { PageHeader("Your taste", onBack = onBack) }
        if (report.isEmpty) {
            item { Text("Nothing to go on yet. Play some songs, or import your YouTube Music history from Settings, and what the app has learned shows up here.", Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
            return@LazyColumn
        }
        item {
            val date = DateFormat.getDateInstance(DateFormat.MEDIUM)
            val hours = report.listenedMs / 3_600_000
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${report.totalPlays} plays · ${report.songCount} songs · ${report.artistCount} artists", style = MaterialTheme.typography.titleMedium)
                Text("${date.format(Date(report.firstAt!!))} to ${date.format(Date(report.lastAt!!))}, about $hours hours of music", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (report.importedPlays > 0) "${report.importedPlays} of them came from your imported YouTube Music history, ${report.totalPlays - report.importedPlays} were played in Mixtape."
                    else "All played in Mixtape. Importing your YouTube Music history from Settings adds the years before.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (report.skippedShare > 0) Text("You skip about ${(report.skippedShare * 100).toInt()}% of what you start; skipped plays don't count towards a song.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item { Section("Your top artists, as Home ranks them") }
        report.topArtists.forEachIndexed { i, a -> item { Row2("${i + 1}. ${a.title}", a.reason()) } }
        item { Section("Your top songs, and why") }
        report.topSongs.forEachIndexed { i, s -> item { Row2("${i + 1}. ${s.title}", "${s.subtitle}\n${s.reason()}") } }
        if (report.byYear.isNotEmpty()) {
            item { Section("Plays by year") }
            val most = report.byYear.maxOf { it.second }.coerceAtLeast(1)
            report.byYear.forEach { (year, n) -> item { Bar("$year", n, n / most.toFloat()) } }
        }
        item {
            val day = report.peakWeekday?.let { java.text.DateFormatSymbols.getInstance().weekdays[it] }
            val hour = report.peakHour?.let { h -> Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, 0) }.let { java.text.DateFormat.getTimeInstance(DateFormat.SHORT).format(it.time) } }
            if (day != null && hour != null) {
                Section("When you listen")
                Text("Mostly around $hour, and most on ${day}s. The time-of-day mixes use that.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item { Text("Worked out on this phone from the history stored on it. Nothing is sent anywhere.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Section(title: String) = Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun Row2(title: String, detail: String) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
    Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
    Text(detail, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Bar(label: String, count: Int, fraction: Float) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.bodySmall)
    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary))
    }
    Text("$count", Modifier.width(56.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
}
