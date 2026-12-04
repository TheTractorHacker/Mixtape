package com.opentune.desktop.mx

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.BrowseItem
import com.opentune.data.model.BrowseType
import com.opentune.data.model.HomeShelf
import com.opentune.data.model.ShelfItem
import com.opentune.data.model.Song
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF0E0E13)
private val Panel = Color(0xFF16161D)
private val Raised = Color(0xFF1E1E27)
private val Accent = Color(0xFFFF5C7A)
private val Muted = Color(0xFF9A9AA8)

@Composable
fun MixtapeApp() {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, onPrimary = Color.White, background = Ink, surface = Panel, onSurface = Color(0xFFF2F2F7),
            surfaceVariant = Raised, onSurfaceVariant = Muted, secondary = Accent,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            val server by MusicAssistant.server.collectAsState()
            if (server == null) ConnectScreen() else MainScreen()
        }
    }
}

// ---- Connect ------------------------------------------------------------------------------

@Composable
private fun ConnectScreen() {
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun connect() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            val result = MusicAssistant.connect(address, token)
            busy = false
            result.onFailure { error = friendly(it) }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.LibraryMusic, null, tint = Accent, modifier = Modifier.size(40.dp))
                Text("Mixtape", fontSize = 34.sp, fontWeight = FontWeight.Bold)
            }
            Text("Your music, from your own Music Assistant server. Nothing else is ever contacted.", color = Muted)
            OutlinedTextField(address, { address = it }, label = { Text("Server address") }, placeholder = { Text("http://10.0.0.4:8095") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                token, { token = it }, label = { Text("Long-lived token") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { connect() }),
            )
            Text("Without http:// or https:// the address is taken as https. Create the token in the Music Assistant web page, from your user profile.", color = Muted, fontSize = 12.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({ connect() }, enabled = !busy && address.isNotBlank() && token.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Text("Connect")
            }
        }
    }
}

internal fun friendly(e: Throwable): String = when {
    e is UnknownHostException -> "Can't find your Music Assistant server. Check that this computer is connected to it (VPN or Wi-Fi) and try again."
    e is ConnectException || e is SocketTimeoutException || e is IOException && e.message.orEmpty().let { "Blocked" !in it && "Music Assistant" !in it } ->
        "Can't reach your Music Assistant server. Check that this computer is connected to it (VPN or Wi-Fi) and try again."
    else -> e.message?.take(200) ?: "Something went wrong."
}

// ---- Navigation -----------------------------------------------------------------------------

internal sealed interface Page {
    data object Home : Page
    data object Songs : Page
    data object Liked : Page
    data object Albums : Page
    data object Artists : Page
    data object Playlists : Page
    data class Search(val query: String) : Page
    data class Detail(val id: String, val type: BrowseType, val title: String) : Page
}

private class Nav {
    val stack = mutableStateListOf<Page>(Page.Home)
    val page: Page get() = stack.last()
    fun go(p: Page) { stack += p }
    fun root(p: Page) { stack.clear(); stack += p }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

@Composable
private fun MainScreen() {
    val nav = remember { Nav() }
    val st by player.state.collectAsState()
    var lyrics by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Likes.refresh() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            Sidebar(nav)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TopBar(nav)
                Box(Modifier.weight(1f).fillMaxWidth()) { Content(nav) }
            }
            if (lyrics && st.current != null) LyricsPane(st)
        }
        PlayerBar(st, lyrics) { lyrics = !lyrics }
    }
}

@Composable
private fun Sidebar(nav: Nav) {
    Column(Modifier.width(210.dp).fillMaxHeight().background(Panel).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.padding(8.dp, 8.dp, 8.dp, 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.LibraryMusic, null, tint = Accent)
            Text("Mixtape", fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        NavItem("Home", Icons.Rounded.Home, nav.page is Page.Home) { nav.root(Page.Home) }
        NavItem("Songs", Icons.Rounded.MusicNote, nav.page is Page.Songs) { nav.root(Page.Songs) }
        NavItem("Liked", Icons.Rounded.Favorite, nav.page is Page.Liked) { nav.root(Page.Liked) }
        NavItem("Albums", Icons.Rounded.Album, nav.page is Page.Albums) { nav.root(Page.Albums) }
        NavItem("Artists", Icons.Rounded.Person, nav.page is Page.Artists) { nav.root(Page.Artists) }
        NavItem("Playlists", Icons.AutoMirrored.Rounded.QueueMusic, nav.page is Page.Playlists) { nav.root(Page.Playlists) }
        Spacer(Modifier.weight(1f))
        val server by MusicAssistant.server.collectAsState()
        Text(server?.name ?: server?.url.orEmpty(), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp, 0.dp))
        Text("Version ${com.opentune.core.BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp, 0.dp))
        TextButton({ player.stop(); MusicAssistant.disconnect() }) { Text("Disconnect", color = Muted) }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (selected) Raised else Color.Transparent).clickable(onClick = onClick).padding(10.dp, 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = if (selected) Accent else Muted, modifier = Modifier.size(20.dp))
        Text(label, color = if (selected) Color.White else Muted)
    }
}

@Composable
private fun TopBar(nav: Nav) {
    var query by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (nav.stack.size > 1) IconButton(onClick = nav::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        OutlinedTextField(
            query, { query = it }, placeholder = { Text("Search your library") }, singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(24.dp),
            modifier = Modifier.width(420.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) nav.go(Page.Search(query.trim())) }),
        )
    }
}

@Composable
private fun Content(nav: Nav) {
    when (val p = nav.page) {
        Page.Home -> HomeView(nav)
        Page.Songs -> SongsView(favorite = false)
        Page.Liked -> SongsView(favorite = true)
        Page.Albums -> BrowseGrid(nav, "Albums") { MusicAssistant.albums(limit = 500) }
        Page.Artists -> BrowseGrid(nav, "Artists") { MusicAssistant.artists(limit = 500) }
        Page.Playlists -> BrowseGrid(nav, "Playlists") { MusicAssistant.playlists(limit = 500) }
        is Page.Search -> SearchView(nav, p.query)
        is Page.Detail -> DetailView(nav, p)
    }
}

// ---- Loading --------------------------------------------------------------------------------

@Composable
private fun <T> Loaded(key: Any?, block: suspend () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember { mutableStateOf(0) }
    val result: State<Result<T>?> = produceState<Result<T>?>(null, key, attempt) {
        value = null
        value = try { Result.success(withContext(Dispatchers.IO) { block() }) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    val r = result.value
    when {
        r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
        r.isFailure -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(friendly(r.exceptionOrNull()!!), color = Muted)
            Spacer(Modifier.height(12.dp))
            Button({ attempt++ }) { Text("Try again") }
        }
        else -> content(r.getOrThrow())
    }
}

@Composable
private fun Cover(url: String?, size: Int, modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(8.dp)) {
    val resolved = remember(url, size) { MusicAssistant.resolveCover(url, size) }
    Box(modifier.clip(shape).background(Raised)) {
        if (resolved != null) AsyncImage(resolved, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

// ---- Views ----------------------------------------------------------------------------------

@Composable
private fun SongsView(favorite: Boolean) {
    Loaded(favorite, { MusicAssistant.tracks(favorite = favorite, limit = 1000) }) { songs ->
        if (songs.isEmpty()) Empty(if (favorite) "Heart a song and it shows up here." else "No songs in your library yet.")
        else SongList(songs, header = if (favorite) "Liked songs" else "Songs")
    }
}

@Composable
private fun Empty(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = Muted) }

@Composable
private fun SongList(songs: List<Song>, header: String? = null, headerContent: (@Composable () -> Unit)? = null) {
    val st by player.state.collectAsState()
    val likes by Likes.ids.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
        if (header != null) item { Text(header, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp)) }
        headerContent?.let { item { it() } }
        item {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ player.playQueue(songs, 0) }) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Play") }
                androidx.compose.material3.OutlinedButton({ player.playQueue(songs.shuffled(), 0) }) { Text("Shuffle") }
            }
        }
        itemsIndexed(songs, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
            val playing = st.current?.videoId == song.videoId
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (playing) Raised else Color.Transparent)
                    .clickable { player.playQueue(songs, i) }.padding(8.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(song.thumbnailUrl, 80, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) Accent else Color.White)
                    Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 13.sp)
                }
                Text(song.albumName.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 13.sp, modifier = Modifier.width(220.dp))
                IconButton({ Likes.toggle(song) }) {
                    val liked = song.videoId in likes
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Unlike" else "Like", tint = if (liked) Accent else Muted)
                }
                Text(song.durationText.orEmpty(), color = Muted, fontSize = 13.sp, modifier = Modifier.width(48.dp))
            }
        }
    }
}

@Composable
private fun BrowseGrid(nav: Nav, title: String, block: suspend () -> List<BrowseItem>) {
    Loaded(title, block) { items ->
        if (items.isEmpty()) Empty("Nothing here yet.")
        else Column(Modifier.fillMaxSize()) {
            Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp))
            LazyVerticalGrid(GridCells.Adaptive(170.dp), Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 0.dp, 16.dp, 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(items, key = { it.browseId }) { BrowseCard(it) { nav.go(Page.Detail(it.browseId, it.type, it.title)) } }
            }
        }
    }
}

@Composable
private fun BrowseCard(item: BrowseItem, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cover(item.thumbnailUrl, 256, Modifier.fillMaxWidth().height(158.dp), if (item.type == BrowseType.ARTIST) CircleShape else RoundedCornerShape(10.dp))
        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        if (item.subtitle.isNotBlank()) Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun DetailView(nav: Nav, page: Page.Detail) {
    if (page.type == BrowseType.ARTIST) {
        Loaded(page.id, { MusicAssistant.artistAlbums(page.id) to MusicAssistant.artistTracks(page.id) }) { (albums, songs) ->
            SongList(songs, header = page.title) {
                if (albums.isNotEmpty()) Column {
                    Text("Albums", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(albums, key = { it.browseId }) { Box(Modifier.width(170.dp)) { BrowseCard(it) { nav.go(Page.Detail(it.browseId, it.type, it.title)) } } }
                    }
                    Text("Songs", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
        }
    } else {
        Loaded(page.id, { if (page.type == BrowseType.PLAYLIST) MusicAssistant.playlistTracks(page.id) else MusicAssistant.albumTracks(page.id) }) { songs ->
            if (songs.isEmpty()) Empty("No songs here.") else SongList(songs, header = page.title)
        }
    }
}

@Composable
private fun SearchView(nav: Nav, query: String) {
    Loaded(query, { MusicAssistant.search(query, limit = 30) }) { r ->
        if (r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty() && r.playlists.isEmpty()) Empty("Nothing found for \"$query\".")
        else SongList(r.songs, header = "Results for \"$query\"") {
            Column {
                listOf("Albums" to r.albums, "Artists" to r.artists, "Playlists" to r.playlists).filter { it.second.isNotEmpty() }.forEach { (name, items) ->
                    Text(name, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(items, key = { it.browseId }) { Box(Modifier.width(170.dp)) { BrowseCard(it) { nav.go(Page.Detail(it.browseId, it.type, it.title)) } } }
                    }
                }
                if (r.songs.isNotEmpty()) Text("Songs", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun HomeView(nav: Nav) {
    Loaded("home", { Triple(MusicAssistant.recentlyPlayed(20), MusicAssistant.recentlyAdded(20), runCatching { MusicAssistant.home() }.getOrDefault(emptyList())) }) { (recent, added, shelves) ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item { Text("Home", fontSize = 26.sp, fontWeight = FontWeight.Bold) }
            if (recent.isNotEmpty()) item { SongShelf("Recently played", recent) }
            if (added.isNotEmpty()) item { SongShelf("Recently added", added) }
            items(shelves.filter { it.items.isNotEmpty() }, key = { it.title }) { ShelfRow(nav, it) }
            if (recent.isEmpty() && added.isEmpty() && shelves.isEmpty()) item { Text("Your library is empty. Add music in Music Assistant and it shows up here.", color = Muted) }
        }
    }
}

@Composable
private fun SongShelf(title: String, songs: List<Song>) {
    Column {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(songs, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(10.dp)).clickable { player.playQueue(songs, i) }.padding(4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Cover(song.thumbnailUrl, 256, Modifier.size(142.dp))
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ShelfRow(nav: Nav, shelf: HomeShelf) {
    Column {
        Text(shelf.title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
        val songs = remember(shelf) { shelf.items.filter { it.videoId != null } }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shelf.items, key = { "${it.videoId}${it.browseId}${it.title}" }) { item ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(10.dp)).clickable { openShelfItem(nav, item, shelf) }.padding(4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Cover(item.thumbnailUrl, 256, Modifier.size(142.dp), if (item.browseId?.contains("/artist/") == true) CircleShape else RoundedCornerShape(10.dp))
                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    if (item.subtitle.isNotBlank()) Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun openShelfItem(nav: Nav, item: ShelfItem, shelf: HomeShelf) {
    val songId = item.videoId
    if (songId != null) {
        val queue = shelf.items.mapNotNull { s -> s.videoId?.let { Song(it, s.title, s.subtitle, s.thumbnailUrl) } }
        player.playQueue(queue, queue.indexOfFirst { it.videoId == songId }.coerceAtLeast(0))
        return
    }
    val id = item.browseId ?: return
    val type = MusicAssistant.browseType(id)
    nav.go(Page.Detail(id, type, item.title))
}

// ---- Likes -----------------------------------------------------------------------------------

internal object Likes {
    val ids = MutableStateFlow<Set<String>>(emptySet())
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    suspend fun refresh() {
        runCatching { ids.value = MusicAssistant.tracks(favorite = true, limit = 5000).map { it.videoId }.toSet() }
    }

    fun toggle(song: Song) {
        val now = song.videoId !in ids.value
        ids.value = if (now) ids.value + song.videoId else ids.value - song.videoId
        scope.launch {
            runCatching { MusicAssistant.setFavorite(song.videoId, now) }.onFailure {
                // The server said no (or can't be reached): put the heart back.
                ids.value = if (now) ids.value - song.videoId else ids.value + song.videoId
            }
        }
    }
}

// ---- Player bar ------------------------------------------------------------------------------

@Composable
private fun PlayerBar(st: Player.State, lyrics: Boolean, onLyrics: () -> Unit) {
    val song = st.current
    val likes by Likes.ids.collectAsState()
    Row(Modifier.fillMaxWidth().height(84.dp).background(Panel).padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (song != null) {
                Cover(song.thumbnailUrl, 160, Modifier.size(60.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(st.error ?: song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (st.error != null) MaterialTheme.colorScheme.error else Muted, fontSize = 13.sp)
                }
                IconButton({ Likes.toggle(song) }) {
                    val liked = song.videoId in likes
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = if (liked) Accent else Muted)
                }
            } else Text("Pick something to play", color = Muted)
        }
        Column(Modifier.weight(1.6f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton({ player.previous() }, enabled = song != null) { Icon(Icons.Rounded.SkipPrevious, "Previous") }
                Box(Modifier.size(44.dp).clip(CircleShape).background(Accent).clickable(enabled = song != null) { player.toggle() }, contentAlignment = Alignment.Center) {
                    if (st.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Color.White)
                    else Icon(if (st.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (st.playing) "Pause" else "Play", tint = Color.White)
                }
                IconButton({ player.next() }, enabled = song != null && st.index + 1 < st.queue.size) { Icon(Icons.Rounded.SkipNext, "Next") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(clock(st.positionMs), color = Muted, fontSize = 12.sp, modifier = Modifier.width(44.dp))
                var drag by remember { mutableStateOf<Float?>(null) }
                Slider(
                    value = drag ?: if (st.durationMs > 0) (st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { drag = it },
                    onValueChangeFinished = { drag?.let { player.seekTo((it * st.durationMs).toLong()) }; drag = null },
                    enabled = song != null && st.durationMs > 0,
                    modifier = Modifier.weight(1f),
                )
                Text(clock(st.durationMs), color = Muted, fontSize = 12.sp, modifier = Modifier.width(44.dp))
            }
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            IconButton(onLyrics) { Icon(Icons.Rounded.Lyrics, "Lyrics", tint = if (lyrics) Accent else Muted) }
            Icon(Icons.Rounded.VolumeUp, null, tint = Muted, modifier = Modifier.size(20.dp))
            Slider(st.volume, { player.setVolume(it) }, modifier = Modifier.width(110.dp))
        }
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// ---- Lyrics ------------------------------------------------------------------------------------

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

@Composable
private fun LyricsPane(st: Player.State) {
    val song = st.current ?: return
    Box(Modifier.width(360.dp).fillMaxHeight().background(Panel)) {
        Loaded(song.videoId, { MusicAssistant.lyrics(song.videoId) }) { lyrics ->
            val synced = remember(lyrics) { lyrics?.second?.takeIf { it.isNotBlank() }?.let(::parseLrc)?.map { LyricLine(it.first, it.second) } }
            when {
                synced != null && synced.isNotEmpty() -> {
                    val active = synced.indexOfLast { it.atMs <= st.positionMs }.coerceAtLeast(0)
                    val state = rememberLazyListState()
                    LaunchedEffect(active) { state.animateScrollToItem((active - 3).coerceAtLeast(0)) }
                    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(synced) { i, line ->
                            Text(line.text.ifBlank { "♪" }, fontSize = if (i == active) 22.sp else 18.sp, fontWeight = if (i == active) FontWeight.Bold else FontWeight.Normal,
                                color = if (i == active) Color.White else Muted, modifier = Modifier.clickable { player.seekTo(line.atMs) })
                        }
                    }
                }
                !lyrics?.first.isNullOrBlank() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp)) {
                    item { Text(lyrics!!.first!!, color = Color.White, lineHeight = 26.sp) }
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No lyrics for this song.", color = Muted) }
            }
        }
    }
}

@Composable
internal fun appIcon() = androidx.compose.ui.res.painterResource("logo/mixtape.png")
