package com.opentune.desktop.mx

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

internal val dim: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
internal val ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface

@Composable
fun MixtapeApp() {
    val st by player.state.collectAsState()
    val blur by UiSettings.blur.collectAsState()
    val cover = st.current?.thumbnailUrl
    val tint by produceState<Color?>(null, cover) { value = withContext(Dispatchers.IO) { CoverTint.of(cover) } }
    MixtapeTheme(if (blur) tint else null) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Backdrop {
                val server by MusicAssistant.server.collectAsState()
                if (server == null) ConnectScreen() else Shell()
            }
        }
    }
}

/** The page's own colour at the bottom and the playing cover's colour washing down from the top. */
@Composable
internal fun Backdrop(content: @Composable () -> Unit) {
    val tint = LocalTint.current
    val base = MaterialTheme.colorScheme.background
    // On a light page the cover's colour is only a pastel wash, so the dark text on top of it stays readable.
    val light = base.luminance() > 0.5f
    val wash = if (tint != null && light) androidx.compose.ui.graphics.lerp(tint, base, 0.8f) else tint
    val target by androidx.compose.animation.animateColorAsState(wash ?: base, tween(700), label = "tint")
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to target, 0.62f to base, 1f to base))) { content() }
}

// ---- Connect ------------------------------------------------------------------------------

@Composable
private fun ConnectScreen() {
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    // How to sign in: user name and password, a one-time join code, or a long-lived token.
    var mode by remember { mutableStateOf(0) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = address.isNotBlank() && when (mode) { 0 -> username.isNotBlank() && password.isNotEmpty(); 1 -> code.isNotBlank(); else -> token.isNotBlank() }
    fun connect() {
        if (busy || !ready) return
        busy = true; error = null
        scope.launch {
            val result = when (mode) {
                0 -> MusicAssistant.signIn(address, username, password)
                1 -> MusicAssistant.signInWithCode(address, code)
                else -> MusicAssistant.connect(address, token)
            }
            busy = false
            result.onFailure { error = friendly(it) }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(460.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface).padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.LibraryMusic, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
                Text("Mixtape", fontSize = 32.sp, fontWeight = FontWeight.Bold)
            }
            Text("Your music, from your own Music Assistant server. Nothing else is ever contacted.", color = dim)
            OutlinedTextField(address, { address = it }, label = { Text("Server address") }, placeholder = { Text("http://10.0.0.4:8095") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("Sign in", mode == 0) { mode = 0 }; Pill("Join code", mode == 1) { mode = 1 }; Pill("Token", mode == 2) { mode = 2 }
            }
            val go = KeyboardActions(onGo = { connect() })
            when (mode) {
                0 -> {
                    OutlinedTextField(username, { username = it }, label = { Text("User name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                    OutlinedTextField(
                        password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = go,
                    )
                    Text("Your password goes only to the address above, once, to get a token; it isn't kept. Over http:// it travels unencrypted.", color = dim, fontSize = 12.sp)
                }
                1 -> {
                    OutlinedTextField(
                        code, { code = it }, label = { Text("Join code") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = go,
                    )
                    Text("In Music Assistant, create a join code for your user and type it here. It works once and expires.", color = dim, fontSize = 12.sp)
                }
                else -> {
                    OutlinedTextField(
                        token, { token = it }, label = { Text("Long-lived token") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = go,
                    )
                    Text("Create the token in the Music Assistant web page, from your user profile.", color = dim, fontSize = 12.sp)
                }
            }
            Text("Without http:// or https:// the address is taken as https.", color = dim, fontSize = 12.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button({ connect() }, enabled = !busy && ready, modifier = Modifier.fillMaxWidth().height(46.dp), shape = CircleShape) {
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

// ---- Navigation ------------------------------------------------------------------------------

internal sealed interface Page {
    data object Home : Page
    data object Songs : Page
    data object Liked : Page
    data object Albums : Page
    data object Artists : Page
    data object Playlists : Page
    data object Settings : Page
    data class Search(val query: String) : Page
    data class Detail(val id: String, val type: BrowseType, val title: String) : Page
}

/** Set by the picture tests to open the window on a page. */
internal var debugStart: Page? = null
internal var debugNowPlaying = false

internal class Nav {
    val stack = mutableStateListOf<Page>(Page.Home)
    val page: Page get() = stack.last()
    fun go(p: Page) { stack += p }
    fun root(p: Page) { stack.clear(); stack += p }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    val canGoBack get() = stack.size > 1
}

@Composable
private fun Shell() {
    val nav = remember { Nav().also { n -> debugStart?.let(n::root) } }
    val st by player.state.collectAsState()
    var nowPlaying by remember { mutableStateOf(debugNowPlaying) }
    var queueOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Likes.refresh() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TransportBar(nav, st, onNowPlaying = { nowPlaying = true }, onLyrics = { if (st.current != null) nowPlaying = true }, onQueue = { queueOpen = !queueOpen }, onInfo = { infoOpen = true })
            NavBar(nav)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Content(nav)
                if (queueOpen) QueuePanel(st, Modifier.align(Alignment.CenterEnd)) { queueOpen = false }
            }
        }
        AnimatedVisibility(nowPlaying && st.current != null, enter = slideInVertically(tween(280)) { it / 3 } + fadeIn(tween(280)), exit = slideOutVertically(tween(220)) { it / 3 } + fadeOut(tween(220))) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Backdrop {
                    NowPlaying(st, onClose = { nowPlaying = false }, onOpen = { page -> nowPlaying = false; nav.go(page) })
                }
            }
        }
        if (infoOpen) st.current?.let { TrackInfo(it) { infoOpen = false } }
    }
}

// ---- The top bar: transport, the song, volume --------------------------------------------------

@Composable
private fun TransportBar(nav: Nav, st: Player.State, onNowPlaying: () -> Unit, onLyrics: () -> Unit, onQueue: () -> Unit, onInfo: () -> Unit) {
    val song = st.current
    val on = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(nav::back, enabled = nav.canGoBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = if (nav.canGoBack) dim else dim.copy(alpha = 0.35f)) }
            IconButton({ player.toggleShuffle() }) { Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (st.shuffle) MaterialTheme.colorScheme.primary else dim) }
            IconButton({ player.previous() }, enabled = song != null) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = on) }
            Box(Modifier.size(42.dp).clip(CircleShape).background(on).clickable(enabled = song != null) { player.toggle() }, contentAlignment = Alignment.Center) {
                if (st.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.background)
                else Icon(if (st.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (st.playing) "Pause" else "Play", tint = MaterialTheme.colorScheme.background, modifier = Modifier.size(26.dp))
            }
            IconButton({ player.next() }, enabled = song != null && (st.index + 1 < st.queue.size || st.repeat == Repeat.ALL)) { Icon(Icons.Rounded.SkipNext, "Next", tint = on) }
            IconButton({ player.cycleRepeat() }) {
                Icon(if (st.repeat == Repeat.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", tint = if (st.repeat != Repeat.OFF) MaterialTheme.colorScheme.primary else dim)
            }
        }
        // The song card: cover, title, artist and the time, with the progress along its bottom edge.
        Box(Modifier.width(520.dp).height(48.dp).clip(RoundedCornerShape(12.dp)).background(on.copy(alpha = 0.09f)).clickable(enabled = song != null, onClick = onNowPlaying)) {
            if (song != null) {
                Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Cover(song.thumbnailUrl, 96, Modifier.size(34.dp), RoundedCornerShape(5.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = on)
                        Text(st.error ?: song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = if (st.error != null) MaterialTheme.colorScheme.error else dim)
                    }
                    Text("${clock(st.positionMs)} / ${clock(st.durationMs)}", fontSize = 12.sp, color = dim)
                }
                val fraction = if (st.durationMs > 0) (st.positionMs.toFloat() / st.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(on.copy(alpha = 0.15f)))
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(fraction).height(2.dp).background(on.copy(alpha = 0.8f)))
            } else Text("Pick something to play", color = dim, modifier = Modifier.align(Alignment.Center), fontSize = 13.sp)
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            Icon(Icons.Rounded.VolumeUp, null, tint = dim, modifier = Modifier.size(20.dp))
            ThinSlider(st.volume, { player.setVolume(it) }, modifier = Modifier.width(150.dp).padding(horizontal = 8.dp))
            IconButton(onLyrics, enabled = song != null) { Icon(Icons.Rounded.Lyrics, "Lyrics", tint = dim) }
            IconButton(onQueue) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = dim) }
            IconButton(onInfo, enabled = song != null) { Icon(Icons.Rounded.Info, "About this song", tint = dim) }
        }
    }
}

@Composable
internal fun sliderColors() = SliderDefaults.colors(
    thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = MaterialTheme.colorScheme.onSurface,
    inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
)

internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// ---- The page tabs -----------------------------------------------------------------------------

@Composable
private fun NavBar(nav: Nav) {
    var query by remember { mutableStateOf("") }
    val tabs = listOf<Pair<String, Page>>("Home" to Page.Home, "Songs" to Page.Songs, "Liked" to Page.Liked, "Albums" to Page.Albums, "Artists" to Page.Artists, "Playlists" to Page.Playlists, "Settings" to Page.Settings)
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f)).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEach { (label, page) -> Pill(label, nav.page == page) { nav.root(page) } }
        }
        Row(
            Modifier.width(250.dp).height(38.dp).clip(CircleShape).background(ink.copy(alpha = 0.08f)).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = dim, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search", color = dim, fontSize = 14.sp)
                androidx.compose.foundation.text.BasicTextField(
                    query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = ink),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) nav.go(Page.Search(query.trim())) }),
                )
            }
        }
    }
}

/** A tab or choice: the chosen one is a solid light pill, the others sit quietly. */
@Composable
internal fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    val on = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.height(34.dp).clip(CircleShape).background(if (selected) on else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 14.sp, color = if (selected) MaterialTheme.colorScheme.background else dim, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1) }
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
        Page.Settings -> SettingsPage()
        is Page.Search -> SearchView(nav, p.query)
        is Page.Detail -> DetailView(nav, p)
    }
}

// ---- Loading -----------------------------------------------------------------------------------

@Composable
internal fun <T> Loaded(key: Any?, block: suspend () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember { mutableStateOf(0) }
    val result: State<Result<T>?> = produceState<Result<T>?>(null, key, attempt) {
        value = null
        value = try { Result.success(withContext(Dispatchers.IO) { block() }) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    val r = result.value
    when {
        r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ink) }
        r.isFailure -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(friendly(r.exceptionOrNull()!!), color = dim)
            Spacer(Modifier.height(12.dp))
            Button({ attempt++ }, shape = CircleShape) { Text("Try again") }
        }
        else -> content(r.getOrThrow())
    }
}

@Composable
internal fun Cover(url: String?, size: Int, modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(8.dp)) {
    val resolved = remember(url, size) { MusicAssistant.resolveCover(url, size) }
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (resolved != null) AsyncImage(resolved, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun PageTitle(text: String) = Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))

// ---- Views -------------------------------------------------------------------------------------

@Composable
private fun SongsView(favorite: Boolean) {
    Loaded(favorite, { MusicAssistant.tracks(favorite = favorite, limit = 1000) }) { songs ->
        if (songs.isEmpty()) Empty(if (favorite) "Heart a song and it shows up here." else "No songs in your library yet.")
        else SongList(songs, header = if (favorite) "Liked songs" else "Songs")
    }
}

@Composable
private fun Empty(text: String) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = dim) }

@Composable
private fun SongList(songs: List<Song>, header: String? = null, headerContent: (@Composable () -> Unit)? = null) {
    val st by player.state.collectAsState()
    val likes by Likes.ids.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp, 8.dp, 24.dp, 24.dp)) {
        if (header != null) item { PageTitle(header) }
        headerContent?.let { item { it() } }
        item {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ player.playQueue(songs, 0) }, shape = CircleShape, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ink, contentColor = MaterialTheme.colorScheme.background)) {
                    Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Play")
                }
                androidx.compose.material3.OutlinedButton({ player.playQueue(songs.shuffled(), 0) }, shape = CircleShape) { Text("Shuffle", color = ink) }
            }
        }
        itemsIndexed(songs, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
            val playing = st.current?.videoId == song.videoId
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (playing) ink.copy(alpha = 0.09f) else Color.Transparent)
                    .clickable { player.playQueue(songs, i) }.padding(8.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Cover(song.thumbnailUrl, 80, Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (playing) MaterialTheme.colorScheme.primary else ink)
                    Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = dim, fontSize = 13.sp)
                }
                Text(song.albumName.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, color = dim, fontSize = 13.sp, modifier = Modifier.width(220.dp))
                IconButton({ Likes.toggle(song) }) {
                    val liked = song.videoId in likes
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Unlike" else "Like", tint = if (liked) MaterialTheme.colorScheme.primary else dim)
                }
                Text(song.durationText.orEmpty(), color = dim, fontSize = 13.sp, modifier = Modifier.width(48.dp))
            }
        }
    }
}

@Composable
private fun BrowseGrid(nav: Nav, title: String, block: suspend () -> List<BrowseItem>) {
    Loaded(title, block) { items ->
        if (items.isEmpty()) Empty("Nothing here yet.")
        else Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
            Box(Modifier.padding(horizontal = 24.dp)) { PageTitle(title) }
            LazyVerticalGrid(GridCells.Adaptive(170.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp, 0.dp, 24.dp, 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(items, key = { it.browseId }) { BrowseCard(it) { nav.go(Page.Detail(it.browseId, it.type, it.title)) } }
            }
        }
    }
}

@Composable
private fun BrowseCard(item: BrowseItem, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cover(item.thumbnailUrl, 256, Modifier.fillMaxWidth().height(158.dp), if (item.type == BrowseType.ARTIST) CircleShape else RoundedCornerShape(12.dp))
        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
        if (item.subtitle.isNotBlank()) Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = dim, fontSize = 13.sp)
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp, 8.dp, 24.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item { Front() }
            if (recent.isNotEmpty()) item { SongShelf("Recently played", recent) }
            if (added.isNotEmpty()) item { SongShelf("Recently added", added) }
            items(shelves.filter { it.items.isNotEmpty() }, key = { it.title }) { ShelfRow(nav, it) }
            if (recent.isEmpty() && added.isEmpty() && shelves.isEmpty()) item { Text("Your library is empty. Add music in Music Assistant and it shows up here.", color = dim) }
        }
    }
}

@Composable
private fun SongShelf(title: String, songs: List<Song>) {
    Column {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(songs, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(12.dp)).clickable { player.playQueue(listOf(song), 0) }.padding(4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Cover(song.thumbnailUrl, 256, Modifier.size(142.dp), RoundedCornerShape(12.dp))
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = dim, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ShelfRow(nav: Nav, shelf: HomeShelf) {
    Column {
        Text(shelf.title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shelf.items, key = { "${it.videoId}${it.browseId}${it.title}" }) { item ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(12.dp)).clickable { openShelfItem(nav, item, shelf) }.padding(4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Cover(item.thumbnailUrl, 256, Modifier.size(142.dp), if (item.browseId?.contains("/artist/") == true) CircleShape else RoundedCornerShape(12.dp))
                    Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    if (item.subtitle.isNotBlank()) Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = dim, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun openShelfItem(nav: Nav, item: ShelfItem, shelf: HomeShelf) {
    val songId = item.videoId
    if (songId != null) {
        // Just this song: when it ends the radio carries on from it, not through its neighbours on the shelf.
        player.playQueue(listOf(Song(songId, item.title, item.subtitle, item.thumbnailUrl)), 0)
        return
    }
    val id = item.browseId ?: return
    nav.go(Page.Detail(id, MusicAssistant.browseType(id), item.title))
}

// ---- Queue and song info -----------------------------------------------------------------------

@Composable
private fun QueuePanel(st: Player.State, modifier: Modifier, onClose: () -> Unit) {
    Column(modifier.width(380.dp).fillMaxHeight().padding(12.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
            TextButton(onClose) { Text("Close", color = dim) }
        }
        if (st.queue.isEmpty()) Text("Nothing queued.", color = dim, modifier = Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
            itemsIndexed(st.queue, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
                val here = i == st.index
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (here) ink.copy(alpha = 0.09f) else Color.Transparent).clickable { player.skipTo(i) }.padding(8.dp, 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Cover(song.thumbnailUrl, 80, Modifier.size(38.dp), RoundedCornerShape(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = if (here) MaterialTheme.colorScheme.primary else ink)
                        Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = dim)
                    }
                    Text(song.durationText.orEmpty(), fontSize = 12.sp, color = dim)
                }
            }
        }
    }
}

@Composable
internal fun TrackInfo(song: Song, onClose: () -> Unit) {
    val info by produceState<MusicAssistant.AudioInfo?>(null, song.videoId) { value = withContext(Dispatchers.IO) { runCatching { MusicAssistant.audioInfo(song.videoId) }.getOrNull() } }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text("Close") } },
        title = { Text("About this song") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Title" to song.title, "Artist" to song.artist, "Album" to song.albumName, "Source" to "Music Assistant",
                    "Stored as" to info?.let { i -> listOfNotNull(i.codec, i.bits?.let { "$it-bit" }, i.sampleRate?.let { "${it / 1000.0} kHz".replace(".0 ", " ") }, i.kbps?.let { "$it kbps" }).joinToString(" · ") },
                    "Played as" to "PCM 44.1 kHz · 16-bit stereo (Sendspin)").forEach { (k, v) ->
                    if (!v.isNullOrBlank()) Row { Text(k, color = dim, modifier = Modifier.width(96.dp)); Text(v) }
                }
            }
        },
    )
}

// ---- Likes -------------------------------------------------------------------------------------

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

@Composable
internal fun appIcon() = androidx.compose.ui.res.painterResource("logo/mixtape.png")
