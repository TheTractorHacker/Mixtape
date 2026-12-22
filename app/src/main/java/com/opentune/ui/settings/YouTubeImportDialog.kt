package com.opentune.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.opentune.data.ma.YouTubeImport
import com.opentune.data.ma.YouTubeTakeout
import com.opentune.ui.components.FloatingDialog
import com.opentune.ui.components.SheetButton
import com.opentune.ui.theme.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Brings your YouTube Music history and saved songs over from a Google Takeout export, so Replay, Wrapped and
 * the mixes know your taste and your saved songs are favorites. The file is read on the phone; nothing is uploaded.
 */
@Composable
fun YouTubeImportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<YouTubeTakeout.Result?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(true) }
    var favorites by remember { mutableStateOf(true) }
    var reading by remember { mutableStateOf<Triple<Long, Long, String>?>(null) }
    var progress by remember { mutableStateOf<YouTubeImport.Progress?>(null) }
    var outcome by remember { mutableStateOf<YouTubeImport.Outcome?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        error = null; data = null; outcome = null
        scope.launch {
            val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            val size = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null } ?: 0L
            reading = Triple(0L, size, "Opening the file")
            val read = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)!!.use { YouTubeTakeout.read(it, name) { bytes, note -> reading = Triple(bytes, size, note) } } }
            }
            reading = null
            read.onSuccess { r -> if (r.isEmpty) error = "No YouTube Music history or library songs found in that file. Use the Takeout .zip with 'YouTube and YouTube Music' selected." else data = r }
                .onFailure { error = "Couldn't read that file." }
        }
    }

    FloatingDialog(
        onDismissRequest = { if ((progress == null && reading == null) || outcome != null) onDismiss() },
        title = { Text("Import from YouTube Music") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val o = outcome
                val p = progress
                val r = reading
                when {
                    r != null -> {
                        Text(if (r.second > 0) "Reading your export: ${r.first / 1_048_576} of ${r.second / 1_048_576} MB" else "Reading your export: ${r.first / 1_048_576} MB", style = MaterialTheme.typography.bodyMedium)
                        if (r.second > 0) LinearProgressIndicator(progress = { (r.first / r.second.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(r.third, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("This stays on your phone; nothing is uploaded.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    o != null -> {
                        Text("Done. ${o.plays} plays of ${o.historySongs} songs added to your history, ${o.favorites} songs hearted on Music Assistant. ${o.unmatchedSongs} songs weren't in your Music Assistant library.")
                        run {
                            val t = com.opentune.data.history.TasteReport.build(com.opentune.data.history.History.records.value)
                            if (!t.isEmpty) {
                                val top = t.topArtists.take(3).joinToString(", ") { it.title }
                                Text("Your history now has ${t.totalPlays} plays across ${t.artistCount} artists, ${t.byYear.first().first} to ${t.byYear.last().first}. Top artists: $top. Most played and your mixes on Home are built from it. See Settings > Listening history > Your taste for the details.", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (o.missing.isNotEmpty()) {
                            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                            Text("Not in Music Assistant:", style = MaterialTheme.typography.labelLarge)
                            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                                o.missing.forEach { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                            }
                            SheetButton("Copy this list", onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(o.missing.joinToString("\n"))) })
                        }
                    }
                    p != null -> {
                        Text(p.stage, style = MaterialTheme.typography.bodyMedium)
                        if (p.total > 0) Text("${p.done} of ${p.total} · ${p.matched} found", style = MaterialTheme.typography.labelLarge)
                        LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        p.recent.forEach { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    data != null -> {
                        val d = data!!
                        Text("Found ${d.history.size} plays and ${d.library.size} saved songs.")
                        if (d.history.isEmpty() && d.sawHistoryFile) Text("The export has a watch history, but no YouTube Music plays were found in it. If your Google account isn't set to English, export again with it set to English, or the plays may not be recognised.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        else if (d.history.isEmpty()) Text("This export has no watch history, so only your saved songs can be imported. In Takeout, tick 'history' under the YouTube options.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(history, { history = it }); Text("Add the plays to my history (Replay, Wrapped, mixes)") }
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(favorites, { favorites = it }); Text("Heart my saved songs on Music Assistant") }
                    }
                    else -> {
                        Text("1. In Google Takeout, export only 'YouTube and YouTube Music', with history included (JSON or HTML both work).\n2. Choose the .zip here.\n\nIt is read on this phone and only matched against your own server: nothing is uploaded. Only songs you also have in Music Assistant are imported.", style = MaterialTheme.typography.bodyMedium)
                        Text("Playlists and likes are better brought over by signing in to YouTube Music inside Music Assistant (its YouTube Music provider); a Takeout holds only video ids for those.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            when {
                outcome != null -> SheetButton("Done", onClick = onDismiss, closes = true)
                progress != null || reading != null -> Unit
                data != null -> SheetButton("Import", enabled = history || favorites, onClick = {
                    progress = YouTubeImport.Progress(0, 0, 0, "Starting")
                    scope.launch {
                        outcome = runCatching { YouTubeImport.run(data!!, history, favorites) { progress = it } }
                            .getOrElse { error = it.message ?: "The import stopped"; progress = null; null }
                    }
                })
                else -> SheetButton("Choose the export", onClick = { picker.launch(arrayOf("application/zip", "application/json", "text/csv", "text/comma-separated-values", "application/octet-stream")) })
            }
        },
        dismissButton = { if ((progress == null && reading == null) || outcome != null) SheetButton("Cancel", onClick = onDismiss, closes = true) },
    )
}
