package com.metrolist.android.ui.screens.friends

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.android.friends.FriendsSharedPlaylists
import com.metrolist.android.friends.PlaylistFeedback
import com.metrolist.android.ui.download.rememberDownloadPermissionGate
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.artist_play_all
import com.metrolist.shared.generated.resources.friends_playlist_copied
import com.metrolist.shared.generated.resources.friends_playlist_copy
import com.metrolist.shared.generated.resources.friends_playlist_download
import com.metrolist.shared.generated.resources.friends_playlist_empty
import com.metrolist.shared.generated.resources.friends_playlist_hidden
import com.metrolist.shared.generated.resources.friends_playlist_limit
import com.metrolist.shared.generated.resources.friends_playlist_more
import com.metrolist.shared.generated.resources.friends_playlist_publish
import com.metrolist.shared.generated.resources.friends_playlist_remove
import com.metrolist.shared.generated.resources.friends_playlist_song_count
import com.metrolist.shared.generated.resources.friends_playlist_update
import com.metrolist.shared.generated.resources.friends_playlist_visible
import com.metrolist.shared.generated.resources.friends_playlist_visibility_help
import com.metrolist.shared.generated.resources.friends_error
import com.metrolist.shared.generated.resources.queued_songs
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun FriendPlaylistSettings(playlists: FriendsSharedPlaylists) {
    PlaylistFeedbackText(playlists)
    val settings = playlists.settings ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.friends_playlist_visible), modifier = Modifier.weight(1f))
        Switch(settings.visible, playlists::setVisibility, enabled = !playlists.busy)
    }
    Text(stringResource(Res.string.friends_playlist_visibility_help), style = MaterialTheme.typography.bodySmall)
    val published = settings.published.associateBy { it.sourceId }
    val sourceIds = playlists.sources.map { it.id }.toSet()
    playlists.sources.forEach { source ->
        HorizontalDivider()
        Text(source.name, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton({ playlists.publish(source) }, enabled = !playlists.busy) {
                Text(
                    stringResource(
                        if (source.id in published) Res.string.friends_playlist_update else Res.string.friends_playlist_publish,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (source.id in published) {
                TextButton({ playlists.unpublish(source.id) }, enabled = !playlists.busy) {
                    Text(stringResource(Res.string.friends_playlist_remove), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
    settings.published.filterNot { it.sourceId in sourceIds }.forEach { entry ->
        HorizontalDivider()
        Text(entry.name, style = MaterialTheme.typography.titleMedium)
        TextButton({ playlists.unpublish(entry.sourceId) }, enabled = !playlists.busy) {
            Text(stringResource(Res.string.friends_playlist_remove), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun FriendPlaylistList(playlists: FriendsSharedPlaylists, onOpen: (String) -> Unit) {
    PlaylistFeedbackText(playlists)
    val items = playlists.summaries ?: return
    if (items.isEmpty()) {
        Text(stringResource(Res.string.friends_playlist_hidden))
    }
    items.forEach { playlist ->
        ProfileAction(
            label = playlist.name + " · " + pluralStringResource(
                Res.plurals.friends_playlist_song_count, playlist.songCount, playlist.songCount,
            ),
            enabled = !playlists.busy,
            onClick = { onOpen(playlist.id) },
        )
    }
}

@Composable
internal fun FriendPlaylistDetail(playlists: FriendsSharedPlaylists) {
    PlaylistFeedbackText(playlists)
    val details = playlists.detail ?: return
    val requireNotifications = rememberDownloadPermissionGate()
    var visibleTracks by rememberSaveable(details.id) { mutableIntStateOf(40) }
    Text(pluralStringResource(Res.plurals.friends_playlist_song_count, details.tracks.size, details.tracks.size))
    ProfileAction(stringResource(Res.string.artist_play_all), !playlists.busy, onClick = { playlists.play() })
    ProfileAction(stringResource(Res.string.friends_playlist_download), !playlists.busy) {
        requireNotifications { playlists.download() }
    }
    ProfileAction(stringResource(Res.string.friends_playlist_copy), !playlists.busy, playlists::copy)
    HorizontalDivider()
    details.tracks.take(visibleTracks).forEachIndexed { index, track ->
        Column(
            Modifier.fillMaxWidth().clickable(enabled = !playlists.busy) { playlists.play(index) }
                .padding(vertical = 5.dp),
        ) {
            Text(track.title, style = MaterialTheme.typography.bodyLarge)
            if (track.artist.isNotBlank()) {
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (visibleTracks < details.tracks.size) {
        ProfileAction(stringResource(Res.string.friends_playlist_more), !playlists.busy) { visibleTracks += 40 }
    }
}

@Composable
private fun PlaylistFeedbackText(playlists: FriendsSharedPlaylists) {
    if (playlists.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val message = when (playlists.feedback) {
        PlaylistFeedback.Failed -> Res.string.friends_error
        PlaylistFeedback.Empty -> Res.string.friends_playlist_empty
        PlaylistFeedback.TooLarge -> Res.string.friends_playlist_limit
        PlaylistFeedback.Copied -> Res.string.friends_playlist_copied
        null -> null
    }
    if (message != null) Text(stringResource(message))
    playlists.queued?.let { (queued, total) ->
        Text(pluralStringResource(Res.plurals.queued_songs, total, queued, total))
    }
}

