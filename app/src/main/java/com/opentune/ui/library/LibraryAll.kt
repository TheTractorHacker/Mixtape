package com.opentune.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.ma.MusicAssistant.LibraryEntry
import com.opentune.data.ma.MusicAssistant.LibraryKind
import com.opentune.data.model.ROW_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.i18n.Tr
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.ErrorState
import com.opentune.ui.components.MessageState
import com.opentune.ui.components.PageHeader
import com.opentune.ui.components.SongListItem
import com.opentune.ui.components.SongRowPlaceholder
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The words each full list uses. */
private val LibraryKind.title get() = when (this) { LibraryKind.SONGS -> "Songs"; LibraryKind.ALBUMS -> "Albums"; LibraryKind.ARTISTS -> "Artists" }
private val LibraryKind.searchHint get() = when (this) { LibraryKind.SONGS -> "Search your songs"; LibraryKind.ALBUMS -> "Search your albums"; LibraryKind.ARTISTS -> "Search your artists" }
private fun LibraryKind.countText(n: Int): String = when (this) {
    LibraryKind.SONGS -> if (n == 1) "1 song" else Tr.f("{0} songs", "%,d".format(n))
    LibraryKind.ALBUMS -> if (n == 1) "1 album" else Tr.f("{0} albums", "%,d".format(n))
    LibraryKind.ARTISTS -> if (n == 1) "1 artist" else Tr.f("{0} artists", "%,d".format(n))
}

/**
 * Holds one full list (and what's typed to narrow it) while the page is open, through rotation and while an album
 * opened from it is on top, so Back lands where the list was left. A new search or server starts a new list.
 */
internal class LibraryListModel(private val kind: LibraryKind) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _pager = MutableStateFlow<LibraryPager<LibraryEntry>?>(null)
    val pager: StateFlow<LibraryPager<LibraryEntry>?> = _pager.asStateFlow()
    private var searching: Job? = null
    private var server: MusicAssistant.Server? = null
    /** The list the page last showed, so only a new one (a new search) goes back to the top. */
    var shown: Any? = null

    init {
        viewModelScope.launch {
            MusicAssistant.server.collect { s ->
                // The same server at its other address (leaving home Wi-Fi) keeps the list and the place in it.
                val changed = (s?.serverId ?: s?.url) != (server?.serverId ?: server?.url) || s?.token != server?.token
                server = s
                if (changed) rebuild()
            }
        }
    }

    fun setQuery(text: String) {
        if (text == _query.value) return
        _query.value = text
        searching?.cancel()
        // A short pause while typing, so each letter doesn't ask the server.
        searching = viewModelScope.launch { delay(350); rebuild() }
    }

    fun clear() = setQuery("").also { searching?.cancel(); rebuild() }

    private fun rebuild() {
        _pager.value?.close()
        if (server == null) { _pager.value = null; return }
        val search = _query.value.trim().takeIf { it.isNotEmpty() }
        _pager.value = LibraryPager(
            viewModelScope,
            names = { it.name to it.sortName },
            // Off the main thread: the request and reading its answer.
            load = { offset, limit -> withContext(Dispatchers.IO) { MusicAssistant.libraryPage(kind, search, limit, offset) } },
            // The count can't be narrowed by a search; the end of a search is found as it's scrolled.
            count = if (search == null) ({ MusicAssistant.libraryCount(kind) }) else null,
            enrich = if (kind == LibraryKind.ARTISTS) ({ rows ->
                val items = rows.mapNotNull { it.item }
                if (items.size != rows.size || items.all { it.thumbnailUrl != null }) rows
                else MusicAssistant.withArtistCovers(items).let { filled -> rows.zip(filled) { r, f -> r.copy(item = f) } }
            }) else null,
        ).also { it.start() }
    }

    override fun onCleared() { _pager.value?.close() }
}

/** Every song, album or artist in the Music Assistant library, A to Z, a page at a time. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryAllScreen(kind: LibraryKind, contentPadding: PaddingValues, actions: SongActions, nav: LibraryNav, onBack: () -> Unit) {
    val model: LibraryListModel = viewModel(key = "library-all:${kind.name}") { LibraryListModel(kind) }
    val query by model.query.collectAsState()
    val pager by model.pager.collectAsState()
    val state = pager?.state?.collectAsState()?.value
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var choosingLetter by remember { mutableStateOf(false) }
    var jumping by remember { mutableStateOf(false) }
    // The rows before the first of the list: header, search box, buttons, count.
    val lead = 4

    // Reads the pages on screen and the one after, as the list scrolls or jumps.
    LaunchedEffect(pager, list) {
        val p = pager ?: return@LaunchedEffect
        snapshotFlow {
            val visible = list.layoutInfo.visibleItemsInfo
            (visible.firstOrNull()?.index ?: 0) to (visible.lastOrNull()?.index ?: 0)
        }.distinctUntilChanged().collect { (first, last) ->
            val from = (first - lead).coerceAtLeast(0)
            val to = (last - lead).coerceAtLeast(0)
            var i = from
            while (i <= to + LibraryPager.PAGE / 2) { p.ensure(i); i += LibraryPager.PAGE / 2 }
            p.ensure(to)
        }
    }
    // A new search starts from the top (but coming back to the page, or turning the phone, keeps the place).
    LaunchedEffect(pager) {
        val p = pager
        if (model.shown != null && model.shown !== p && list.firstVisibleItemIndex > lead) list.scrollToItem(lead)
        model.shown = p
    }

    // A jump lands the letter's first row clear of the status bar, not under it.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val topInset = WindowInsets.statusBars.getTop(density) + with(density) { 8.dp.roundToPx() }
    val jumpTo: (String) -> Unit = { letter ->
        val p = pager
        if (p != null) scope.launch {
            jumping = true
            try {
                val at = p.indexOf(letter)
                if (at != null) list.scrollToItem(lead + at, -topInset)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                com.opentune.data.Pills.error("Couldn't reach the server")
            } finally {
                jumping = false
            }
        }
    }
    val source = Tr.t(kind.title)
    var queueing by remember { mutableStateOf<Job?>(null) }
    val playAt: (Int) -> Unit = { index ->
        val p = pager
        if (p != null) {
            // Only the latest tap plays.
            queueing?.cancel()
            queueing = scope.launch {
                // Read the rest of the queue first: only the pages scrolled past are here.
                p.fill(index - 50, index + 300)
                val (rows, at) = p.around(index)
                val songs = rows.mapNotNull { it.song }
                if (songs.size == rows.size && songs.isNotEmpty()) actions.playAll(songs, at, false, source)
            }
        }
    }
    val shuffleAll: () -> Unit = {
        scope.launch {
            val songs = if (query.isBlank()) runCatching { MusicAssistant.randomTracks(200) }.getOrDefault(emptyList())
            else pager?.let { p -> p.fill(0, 499); p.around(0, 0, 499).first.mapNotNull { it.song } }.orEmpty()
            if (songs.isEmpty()) com.opentune.data.Pills.error("Couldn't reach the server")
            else actions.playAll(songs, 0, query.isNotBlank(), source)
        }
    }

    if (choosingLetter) LetterDialog(onDismiss = { choosingLetter = false }) { letter -> choosingLetter = false; jumpTo(letter) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            item(key = "header") { PageHeader(source, onBack = onBack) }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = model::setQuery,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text(kind.searchHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) ({
                        IconButton(onClick = { model.clear(); focus.clearFocus() }) { Icon(Icons.Rounded.Close, "Clear search") }
                    }) else null,
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                )
            }
            item(key = "buttons") {
                // Nothing to play or jump through while the list is empty or couldn't be read.
                if (pager != null && state != null && !(state.complete && state.size == 0) && !(state.pages.isEmpty() && state.error != null)) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (kind == LibraryKind.SONGS) {
                            Button(onClick = { playAt(0) }, enabled = state[0] != null, modifier = Modifier.heightIn(min = 52.dp)) {
                                Icon(Icons.Rounded.PlayArrow, null); Text("Play", Modifier.padding(start = 6.dp))
                            }
                            FilledTonalButton(onClick = shuffleAll, modifier = Modifier.heightIn(min = 52.dp)) {
                                Icon(Icons.Rounded.Shuffle, null); Text("Shuffle", Modifier.padding(start = 6.dp))
                            }
                        }
                        if (state.field != null) OutlinedButton(onClick = { choosingLetter = true }, enabled = !jumping, modifier = Modifier.heightIn(min = 52.dp)) {
                            if (jumping) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.SortByAlpha, null)
                            Text("Jump to letter", Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
            item(key = "count") {
                val total = state?.total
                if (total != null && total > 0) Text(
                    kind.countText(total),
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                pager == null -> item(key = "no-server") {
                    MessageState(
                        Icons.Rounded.Dns, "Not connected to your music",
                        message = "Connect to your Music Assistant server in Settings to see all your music here.",
                        action = { Button(onClick = nav.settings, modifier = Modifier.heightIn(min = 52.dp)) { Text("Open Settings") } },
                    )
                }
                state == null || state.starting -> items(8, key = { "wait:$it" }) { SongRowPlaceholder() }
                state.pages.isEmpty() && state.error != null -> item(key = "error") {
                    ErrorState(Tr.t("Couldn't reach your music server. Check the connection and try again."), onRetry = { pager?.retry() })
                }
                state.complete && state.size == 0 -> item(key = "empty") {
                    MessageState(
                        if (kind == LibraryKind.ARTISTS) Icons.Rounded.Person else if (kind == LibraryKind.ALBUMS) Icons.Rounded.Album else Icons.Rounded.MusicNote,
                        if (query.isBlank()) Tr.f("No {0} yet", Tr.t(kind.title).lowercase()) else Tr.f("Nothing matches \"{0}\"", query.trim()),
                        message = if (query.isBlank()) "Music added to your Music Assistant library shows up here." else "Check the spelling, or try fewer words.",
                        action = if (query.isBlank()) null else ({ OutlinedButton(onClick = { model.clear() }) { Text("Clear search") } }),
                    )
                }
                else -> {
                    val s = state
                    items(s.size, key = { "row:$it" }, contentType = { if (s[it] == null) "wait" else "row" }) { i ->
                        val row = s[i]
                        val song = row?.song
                        val item = row?.item
                        when {
                            song != null -> SongRow(song, i, actions, playAt)
                            item != null -> ItemRow(item, round = kind == LibraryKind.ARTISTS) { nav.browse(item.browseId) }
                            else -> SongRowPlaceholder()
                        }
                    }
                    if (!s.complete || s.failed.isNotEmpty()) item(key = "more") {
                        if (s.error != null) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Couldn't load more", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                TextButton(onClick = { pager?.retry() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
                            }
                        } else {
                            LaunchedEffect(s.size) { pager?.ensure(s.size) }
                            Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                        }
                    }
                }
            }
        }
        // Far down a long list: back to the top in one tap.
        // Past the buttons, the letters stay to hand too.
        val far by remember(list) { derivedStateOf { list.firstVisibleItemIndex > lead + 30 } }
        val pastButtons by remember(list) { derivedStateOf { list.firstVisibleItemIndex > lead } }
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (pastButtons && state?.field != null && !jumping) SmallFloatingActionButton(
                onClick = { choosingLetter = true },
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Rounded.SortByAlpha, "Jump to letter") }
            if (far) SmallFloatingActionButton(
                onClick = { scope.launch { list.scrollToItem(0) } },
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Rounded.KeyboardArrowUp, "Back to the top") }
        }
    }
    DisposableEffect(Unit) { onDispose { focus.clearFocus() } }
}

@Composable
private fun SongRow(song: Song, index: Int, actions: SongActions, playAt: (Int) -> Unit) {
    SongListItem(
        song = song,
        onClick = { playAt(index) },
        isCurrent = song.videoId == actions.currentVideoId,
        isPlaying = actions.isPlaying,
        onPlayNext = { actions.playNext(song) },
        onAddToQueue = { actions.addToQueue(song) },
    )
}

/** An album or artist line: picture, name and who it's by, opening its page. */
@Composable
private fun ItemRow(item: com.opentune.data.model.BrowseItem, round: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick, role = Role.Button).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(
            item.thumbnailUrl.artworkAt(ROW_ART_PX),
            Modifier.size(56.dp),
            if (round) CircleShape else MaterialTheme.shapes.small,
            placeholder = if (round) Icons.Rounded.Person else Icons.Rounded.Album,
        )
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.subtitle.isNotBlank()) Text(
                item.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A grid of big letters to jump the list to; # is everything before A. Scrolls when the screen is short. */
@Composable
private fun LetterDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    com.opentune.ui.components.FloatingDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") } },
        title = { Text("Jump to letter") },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(52.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.heightIn(max = 420.dp),
            ) {
                items(AtoZ.LETTERS, key = { it }) { letter ->
                    Surface(
                        onClick = { onPick(letter) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), Alignment.Center) {
                            Text(
                                letter, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center, maxLines = 1,
                            )
                        }
                    }
                }
            }
        },
    )
}
