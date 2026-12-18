package com.metrolist.android.friends

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.state.GlobalYouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.compose.koinInject

@Serializable
internal data class PublicPlaylistSummary(val id: String, val name: String, val songCount: Int)

@Serializable
internal data class PublicPlaylistTrack(val id: String, val title: String, val artist: String) {
    fun toSongItem() = SongItem(
        id = id,
        title = title,
        thumbnail = null,
        artists = if (artist.isBlank()) emptyList() else listOf(ArtistTiny(id = null, name = artist)),
        album = null,
    )
}

@Serializable
internal data class PublicPlaylist(val id: String, val name: String, val tracks: List<PublicPlaylistTrack>)

@Serializable
internal data class PublishedSource(val sourceId: String, val name: String)

@Serializable
internal data class PublicPlaylistSettings(val visible: Boolean, val published: List<PublishedSource>)

internal enum class PlaylistFeedback { Failed, Empty, TooLarge, Copied }

@Composable
internal fun rememberFriendsSharedPlaylists(): FriendsSharedPlaylists {
    val api = FriendsApi.get(LocalContext.current)
    val account by api.account.collectAsState()
    val scope = rememberCoroutineScope()
    val database: MusicDatabase = koinInject()
    val downloads: SongDownloadManager = koinInject()
    val player = LocalPlayerConnection.current
    return remember(api, account, scope, database, downloads, player) {
        FriendsSharedPlaylists(api, account, scope, database, downloads, player)
    }
}

internal class FriendsSharedPlaylists(
    private val api: FriendsApi,
    private val account: String?,
    private val scope: CoroutineScope,
    private val database: MusicDatabase,
    private val downloads: SongDownloadManager,
    private val player: PlayerConnection?,
) {
    var busy by mutableStateOf(false)
        private set
    var settings by mutableStateOf<PublicPlaylistSettings?>(null)
        private set
    var sources by mutableStateOf<List<PlaylistEntity>>(emptyList())
        private set
    var summaries by mutableStateOf<List<PublicPlaylistSummary>?>(null)
        private set
    var detail by mutableStateOf<PublicPlaylist?>(null)
        private set
    var feedback by mutableStateOf<PlaylistFeedback?>(null)
        private set
    var queued by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    private var friendId: String? = null

    fun clearDetail() {
        detail = null
        feedback = null
        queued = null
    }

    fun openSettings() = perform {
        settings = null
        refreshSettings()
        sources = database.dao().playlistsByNameAsc().first().map { it.playlist }.filter {
            it.id !in setOf(
                PlaylistEntity.LIKED_PLAYLIST_ID,
                PlaylistEntity.DOWNLOADED_PLAYLIST_ID,
                PlaylistEntity.MONTHLY_MOST_PLAYLIST_ID,
                PlaylistEntity.WEEKLY_MOST_PLAYLIST_ID,
            )
        }
    }

    fun setVisibility(visible: Boolean) = perform {
        action("playlists_visibility", buildJsonObject { put("visible", visible) })
        refreshSettings()
    }

    fun publish(playlist: PlaylistEntity) = perform {
        val browseId = playlist.browseId
        val songs = if (playlist.isLocal || browseId == null) {
            database.dao().playlistSongs(playlist.id).first().mapNotNull { row ->
                row.takeIf { it.songs.isNotEmpty() }?.toSongItem()
            }
        } else {
            val repository = GlobalYouTube.repository
            val initial = repository.getPlaylistPageData(browseId, applyContentFilters = false)
            check(!initial.isOffline)
            repository.completePlaylistPage(initial, applyContentFilters = false).songs
        }
        val publicTracks = songs.mapNotNull { song ->
            if (song.isLocal || song.isUploaded || song.isUnavailable || !videoId.matches(song.id)) return@mapNotNull null
            val title = song.title.trim().take(160).ifBlank { return@mapNotNull null }
            PublicPlaylistTrack(song.id, title, song.artists.joinToString(", ") { it.name }.take(160))
        }
        if (publicTracks.isEmpty()) {
            feedback = PlaylistFeedback.Empty
            return@perform
        }
        if (publicTracks.size > 1_000) {
            feedback = PlaylistFeedback.TooLarge
            return@perform
        }
        action("playlist_publish", buildJsonObject {
            put("sourceId", playlist.id)
            put("name", playlist.name.trim().take(160))
            put("tracks", friendsJson.encodeToJsonElement(ListSerializer(PublicPlaylistTrack.serializer()), publicTracks))
        })
        refreshSettings()
    }

    fun unpublish(sourceId: String) = perform {
        action("playlist_unpublish", buildJsonObject { put("sourceId", sourceId) })
        refreshSettings()
    }

    fun openFriend(id: String) = perform {
        friendId = id
        summaries = null
        detail = null
        val data = action("friend_playlists", buildJsonObject { put("friendId", id) })
        summaries = friendsJson.decodeFromJsonElement(ListSerializer(PublicPlaylistSummary.serializer()), data)
    }

    fun openPlaylist(id: String) = perform {
        detail = null
        detail = fetchPlaylist(id)
    }

    fun play(index: Int = 0) = perform {
        val fresh = fetchPlaylist(detail?.id ?: return@perform)
        val song = detail?.tracks?.getOrNull(index)
        val newIndex = fresh.tracks.getOrNull(index).takeIf { it == song }?.let { index }
            ?: fresh.tracks.indexOfFirst { it == song }.coerceAtLeast(0)
        player?.playQueue(fresh.tracks.map(PublicPlaylistTrack::toSongItem), newIndex, fresh.name, finite = true)
            ?: throw FriendsFailure("playback_unavailable")
    }

    fun download() = perform {
        val fresh = fetchPlaylist(detail?.id ?: return@perform)
        val songs = fresh.tracks.distinctBy { it.id }.map(PublicPlaylistTrack::toSongItem)
        queued = downloads.downloadAll(songs) to songs.size
    }

    fun copy() = perform {
        val fresh = fetchPlaylist(detail?.id ?: return@perform)
        val songs = fresh.tracks.map(PublicPlaylistTrack::toSongItem)
        val entity = PlaylistEntity(name = fresh.name, isLocal = true)
        database.withDatabaseTransaction {
            val dao = database.dao()
            dao.insert(entity)
            songs.distinctBy { it.id }.forEach { dao.upsertHistorySong(it) }
            songs.forEachIndexed { position, song ->
                dao.insert(PlaylistSongMap(playlistId = entity.id, songId = song.id, position = position))
            }
        }
        PlaylistChanges.notifyChanged(entity.id)
        feedback = PlaylistFeedback.Copied
    }

    private suspend fun refreshSettings() {
        settings = friendsJson.decodeFromJsonElement(PublicPlaylistSettings.serializer(), action("playlists_settings"))
    }

    private suspend fun fetchPlaylist(id: String): PublicPlaylist {
        val data = action("friend_playlist", buildJsonObject {
            put("friendId", friendId ?: throw FriendsFailure("playlist_unavailable"))
            put("id", id)
        })
        if (data == JsonNull) {
            detail = null
            throw FriendsFailure("playlist_unavailable")
        }
        return friendsJson.decodeFromJsonElement(PublicPlaylist.serializer(), data)
    }

    private suspend fun action(name: String, payload: JsonObject = buildJsonObject {}) =
        api.action(name, payload, account)

    private fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        feedback = null
        queued = null
        scope.launch {
            try {
                block()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: FriendsFailure) {
                feedback = if (failure.reason == "playlist_size") PlaylistFeedback.TooLarge else PlaylistFeedback.Failed
            } catch (_: Exception) {
                feedback = PlaylistFeedback.Failed
            } finally {
                busy = false
            }
        }
    }

    companion object {
        private val videoId = Regex("[A-Za-z0-9_-]{11}")
    }
}
