package com.opentune.data

import android.content.Context
import com.opentune.data.ma.MusicAssistant
import com.opentune.data.model.ArtistPage
import com.opentune.data.model.BrowseItem
import com.opentune.data.model.BrowseType
import com.opentune.data.model.HistoryPage
import com.opentune.data.model.HistorySection
import com.opentune.data.model.HomeShelf
import com.opentune.data.model.MoodGenreSection
import com.opentune.data.model.PlaylistPrivacy
import com.opentune.data.model.SearchFilter
import com.opentune.data.model.SearchResult
import com.opentune.data.model.ShelfItem
import com.opentune.data.model.Song
import com.opentune.data.reco.HomeSeed
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** An album or playlist page, ready to show. */
@Serializable
data class Collection(
    val browseId: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val songs: List<Song>,
    /** Made by this account, so it can be edited; null when unknown. */
    val owned: Boolean? = null,
    /** Who can see it; Music Assistant has no such setting. */
    val privacy: PlaylistPrivacy? = null,
)

/** A playlist as it stands on the server, read to bring a linked playlist up to date. */
/** Kept for the screens that still catch it; Music Assistant never raises it. */
class LibrarySignedOut : Exception("Not signed in")

class RemotePlaylist(val title: String, val privacy: PlaylistPrivacy?, val songs: List<Song>)

/**
 * The screens' one way to the music: every call runs off the main thread and
 * returns parsed models. The source is the Music Assistant server (see
 * [MusicAssistant]); the signatures are the ones the screens already used.
 */
object MusicRepository {
    private var homeFile: File? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _homeMore = MutableStateFlow<List<HomeShelf>>(emptyList())

    /** Home's shelves past the first page. Music Assistant sends them all at once, so this stays empty. */
    val homeMore: StateFlow<List<HomeShelf>> = _homeMore.asStateFlow()
    private val _seeds = MutableStateFlow<List<HomeSeed.Artist>>(emptyList())
    val seeds: StateFlow<List<HomeSeed.Artist>> = _seeds.asStateFlow()

    /** Remembers where Home is kept, and returns what it showed last time so the app opens on it. */
    fun init(context: Context): List<HomeShelf>? {
        val f = File(context.filesDir, "home.json")
        homeFile = f
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(ListSerializer(HomeShelf.serializer()), text) }.getOrNull()
    }

    fun refreshHomeRecommendations() {}

    fun refreshPicks(): kotlinx.coroutines.Deferred<List<HomeShelf>> = scope.async { emptyList() }

    suspend fun home(): List<HomeShelf> = io {
        val fed = MusicAssistant.home().filter { it.items.isNotEmpty() }
        val shelves = fed.ifEmpty {
            // A fresh server has no history to recommend from: show what the library holds.
            listOfNotNull(
                MusicAssistant.albums(limit = 20, orderBy = "timestamp_added_desc").takeIf { it.isNotEmpty() }
                    ?.let { HomeShelf("Recently added", it.map(::shelfItem)) },
                MusicAssistant.artists(limit = 20).takeIf { it.isNotEmpty() }?.let { HomeShelf("Artists", it.map(::shelfItem)) },
            )
        }
        val filtered = ContentFilter.shelves(shelves)
        runCatching { homeFile?.writeText(json.encodeToString(ListSerializer(HomeShelf.serializer()), filtered)) }
        filtered
    }

    suspend fun personalArtists(): List<ExploreFeed.Artist> = io {
        MusicAssistant.artists(favorite = true, limit = 30).ifEmpty { MusicAssistant.artists(limit = 30) }
            .map { ExploreFeed.Artist(it.browseId, it.title, it.thumbnailUrl) }
    }

    /** Charts are a streaming-service idea; Music Assistant has none. */
    suspend fun chartArtists(country: String?): List<ExploreFeed.Artist> = emptyList()

    suspend fun moodsAndGenres(): List<MoodGenreSection> = emptyList()

    /** A page of shelves for an Explore-style id. Only "new releases" has an equivalent: what was added last. */
    suspend fun shelves(browseId: String, params: String?): List<HomeShelf> = io {
        if (browseId != "FEmusic_new_releases") return@io emptyList()
        ContentFilter.shelves(
            listOf(HomeShelf("Recently added", MusicAssistant.albums(limit = 40, orderBy = "timestamp_added_desc").map(::shelfItem))).filter { it.items.isNotEmpty() },
        )
    }

    suspend fun search(query: String, filter: SearchFilter): List<SearchResult> = io {
        val r = MusicAssistant.searchForgiving(query)
        val rows = ArrayList<SearchResult>()
        fun songs() = r.songs.forEachIndexed { i, s -> rows += if (i == 0 && filter == SearchFilter.ALL) SearchResult.TopTrack(s) else SearchResult.Track(s) }
        fun browse(items: List<BrowseItem>) = items.forEach { rows += SearchResult.Browse(it) }
        when (filter) {
            SearchFilter.ALL -> { songs(); browse(r.artists); browse(r.albums); browse(r.playlists) }
            SearchFilter.SONGS -> songs()
            SearchFilter.VIDEOS -> Unit
            SearchFilter.ALBUMS -> browse(r.albums)
            SearchFilter.ARTISTS -> browse(r.artists)
            SearchFilter.PLAYLISTS -> browse(r.playlists)
        }
        ContentFilter.results(rows)
    }

    suspend fun suggestions(input: String): List<String> = io {
        val r = MusicAssistant.searchForgiving(input, limit = 5)
        (r.songs.map { it.title } + r.albums.map { it.title } + r.artists.map { it.title }).distinct().take(8)
    }

    suspend fun collection(browseId: String, onPage: ((Collection) -> Unit)? = null): Collection = io {
        val type = MusicAssistant.browseType(browseId)
        val head = runCatching { MusicAssistant.item(browseId) }.getOrNull()
        val songs = when (type) {
            BrowseType.ALBUM -> MusicAssistant.albumTracks(browseId)
            BrowseType.PLAYLIST -> MusicAssistant.playlistTracks(browseId)
            BrowseType.ARTIST -> MusicAssistant.artistTracks(browseId)
            BrowseType.OTHER -> emptyList()
        }
        val page = Collection(
            browseId = browseId,
            title = head?.title ?: songs.firstOrNull()?.albumName.orEmpty(),
            subtitle = head?.subtitle ?: songs.firstOrNull()?.artist.orEmpty(),
            thumbnailUrl = head?.thumbnailUrl ?: songs.firstOrNull()?.thumbnailUrl,
            songs = ContentFilter.songs(songs),
            owned = if (type == BrowseType.PLAYLIST) true else null,
        )
        onPage?.invoke(page)
        page
    }

    suspend fun remotePlaylist(playlistId: String): RemotePlaylist = io {
        val head = runCatching { MusicAssistant.item(playlistId) }.getOrNull()
        RemotePlaylist(head?.title.orEmpty(), null, MusicAssistant.playlistTracks(playlistId))
    }

    /** The favorites, whole, for the liked sync. */
    suspend fun accountLikedSongs(): List<Song> = io {
        val all = ArrayList<Song>()
        var offset = 0
        while (offset < 20_000) {
            val page = MusicAssistant.tracks(favorite = true, limit = 500, offset = offset)
            all += page
            if (page.size < 500) break
            offset += page.size
        }
        all.distinctBy { it.videoId }
    }

    /** What the server last played, newest first. */
    suspend fun accountHistory(): HistoryPage = io {
        HistoryPage(listOf(HistorySection("Recently played", MusicAssistant.recentlyPlayed(100))), null)
    }

    suspend fun artist(browseId: String): ArtistPage = io {
        val head = runCatching { MusicAssistant.item(browseId) }.getOrNull()
        val albums = MusicAssistant.artistAlbums(browseId)
        val top = MusicAssistant.artistTracks(browseId)
        ContentFilter.artist(
            ArtistPage(
                songs = top.take(10),
                moreSongsBrowseId = null,
                sections = listOfNotNull(albums.takeIf { it.isNotEmpty() }?.let { HomeShelf("Albums", it.map(::shelfItem)) }),
                thumbnailUrl = head?.thumbnailUrl,
                name = head?.title,
            ),
        )
    }

    suspend fun artistItems(browseId: String, params: String?): List<ShelfItem> = io {
        MusicAssistant.artistAlbums(browseId).map(::shelfItem).filterNot { ContentFilter.hideExplicit && it.explicit }
    }

    suspend fun libraryPlaylists(): List<ShelfItem> = io { MusicAssistant.playlists(limit = 500).map(::shelfItem) }

    /** The songs to play on after [videoId]. Music Assistant has no radio command; the player continues its own queue. */
    suspend fun watchQueue(videoId: String): List<Song> = emptyList()

    suspend fun artistIdFor(song: Song): String? = song.artistId

    suspend fun artistIdFor(song: Song, name: String): String? {
        val first = song.artist.split(", ", " & ").first().trim()
        if (name.equals(first, ignoreCase = true)) song.artistId?.let { return it }
        val found = io { runCatching { MusicAssistant.artists(search = name, limit = 5) }.getOrDefault(emptyList()) }
        return (found.firstOrNull { it.title.equals(name, ignoreCase = true) } ?: found.firstOrNull())?.browseId
    }

    /** An artist in your library by name, for a chip that says "25 hours of X". */
    suspend fun artistIdByName(name: String): String? {
        val found = io { runCatching { MusicAssistant.artists(search = name, limit = 5) }.getOrDefault(emptyList()) }
        return found.firstOrNull { it.title.equals(name, ignoreCase = true) }?.browseId
    }

    suspend fun albumIdFor(song: Song): String? = song.albumId

    /** What a browse id opens. */
    fun typeOf(browseId: String): BrowseType = MusicAssistant.browseType(browseId)

    private fun shelfItem(b: BrowseItem) = ShelfItem(b.title, b.subtitle, b.thumbnailUrl, null, b.browseId, b.explicit)

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}
