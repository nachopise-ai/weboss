package com.metrolist.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.metrolist.android.R
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.model.isEditablePlaylistId
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.state.GlobalYouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val MUSIC_ORIGIN = "https://music.youtube.com"
private val playlistIdPattern = Regex("[A-Za-z0-9_-]{1,128}")

internal data class PlaylistInvitation(val playlistId: String, val token: String)

internal fun playlistCollaborationInvite(rawUrl: String): PlaylistInvitation? {
    val uri = rawUrl.trim().toUri()
    if (!uri.isHierarchical || uri.scheme != "https" ||
        uri.host !in setOf("music.youtube.com", "www.youtube.com", "youtube.com", "m.youtube.com") ||
        uri.path != "/playlist"
    ) return null
    val id = uri.getQueryParameter("list")?.removePrefix("VL") ?: return null
    val token = uri.getQueryParameter("jct") ?: return null
    return PlaylistInvitation(id, token).takeIf {
        playlistIdPattern.matches(id) && id.isEditablePlaylistId() && token.isNotBlank() && token.length <= 2048
    }
}

private class CollaborationRejected(val statusCode: Int) : Exception()

private suspend fun editCollaboration(playlistId: String, action: JSONObject): JSONObject {
    val id = playlistId.removePrefix("VL")
    require(playlistIdPattern.matches(id) && id.isEditablePlaylistId())
    return collaborationRequest(
        "browse/edit_playlist",
        JSONObject().put("playlistId", id).put("actions", JSONArray().put(action)),
    ).also { response ->
        val status = response.optString("status")
        check(
            status == "STATUS_SUCCEEDED" ||
                (status.isEmpty() && action.getString("action") == "ACTION_JOIN_COLLABORATION" &&
                    response.optJSONObject("error") == null && canAddToCollaborativePlaylist(id)),
        )
    }
}

internal suspend fun canAddToCollaborativePlaylist(playlistId: String): Boolean {
    val id = playlistId.removePrefix("VL")
    if (!id.isEditablePlaylistId() || !GlobalYouTube.innerTube.hasSapCookieAuth()) return false
    return try {
        val contents = collaborationRequest("playlist/get_add_to_playlist", JSONObject().put("playlistId", "LM"))
            .optJSONArray("contents") ?: return false
        (0 until contents.length()).any { index ->
            val playlists = contents.optJSONObject(index)
                ?.optJSONObject("addToPlaylistRenderer")?.optJSONArray("playlists") ?: return@any false
            (0 until playlists.length()).any { position ->
                playlists.optJSONObject(position)?.optJSONObject("playlistAddToOptionRenderer")
                    ?.optString("playlistId")?.removePrefix("VL") == id
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}

private suspend fun collaborationRequest(endpoint: String, payload: JSONObject): JSONObject {
    val tube = GlobalYouTube.innerTube
    val session = tube.sessionSnapshot()
    require(tube.hasSapCookieAuth(session))
    val result = runInterruptible(Dispatchers.IO) {
        val client = YouTubeClient.WEB_REMIX
        val timestamp = System.currentTimeMillis() / 1000
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$timestamp ${session.sapisid} $MUSIC_ORIGIN".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val clientContext = client.toContext(session.locale, session.visitorData, session.dataSyncId)
        payload.put("context", JSONObject(Json.encodeToString(clientContext)))
        val connection = URL("$MUSIC_ORIGIN/youtubei/v1/$endpoint?prettyPrint=false").openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", client.userAgent)
            connection.setRequestProperty("Cookie", requireNotNull(session.cookie))
            connection.setRequestProperty("Authorization", "SAPISIDHASH ${timestamp}_$digest")
            connection.setRequestProperty("Origin", MUSIC_ORIGIN)
            connection.setRequestProperty("X-Origin", MUSIC_ORIGIN)
            connection.setRequestProperty("Referer", "$MUSIC_ORIGIN/")
            connection.setRequestProperty("X-Goog-AuthUser", session.authUser)
            connection.setRequestProperty("X-Goog-Api-Format-Version", "1")
            connection.setRequestProperty("X-YouTube-Client-Name", client.clientId)
            connection.setRequestProperty("X-YouTube-Client-Version", client.clientVersion)
            session.delegatedSessionId?.let { connection.setRequestProperty("X-Goog-PageId", it) }
            session.visitorData?.let { connection.setRequestProperty("X-Goog-Visitor-Id", it) }
            if (tube.sessionSnapshot().generation != session.generation) throw CancellationException()
            connection.outputStream.use { it.write(payload.toString().toByteArray()) }
            val status = connection.responseCode
            if (status !in 200..299) throw CollaborationRejected(status)
            val raw = connection.inputStream.bufferedReader().use { reader ->
                val body = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count == -1) break
                    check(body.length + count <= 1_048_576)
                    body.append(buffer, 0, count)
                }
                body.toString()
            }
            JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }
    if (tube.sessionSnapshot().generation != session.generation) throw CancellationException()
    return result
}

@Composable
internal fun PlaylistCollaborationDialog(
    onDismiss: () -> Unit,
    playlistId: String? = null,
    initialUrl: String = "",
    onJoined: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var offerUnlisted by remember { mutableStateOf(false) }
    val invitation = playlistCollaborationInvite(url)
    val signedIn = GlobalYouTube.innerTube.hasSapCookieAuth()
    val inviting = playlistId != null
    val title = if (inviting) R.string.playlist_collaboration else R.string.playlist_collaboration_join
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(title)) },
        text = {
            Column {
                when {
                    !signedIn -> Text(stringResource(R.string.playlist_collaboration_login))
                    offerUnlisted -> Text(stringResource(R.string.playlist_collaboration_unlisted_message))
                    inviting -> Text(stringResource(R.string.playlist_collaboration_invite_message))
                    else -> OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; failed = false },
                        label = { Text(stringResource(R.string.playlist_collaboration_link)) },
                        singleLine = true,
                        enabled = !busy,
                    )
                }
                if (failed && !offerUnlisted) Text(stringResource(R.string.playlist_collaboration_error))
            }
        },
        confirmButton = {
            TextButton(
                enabled = signedIn && !busy && (inviting || invitation != null),
                onClick = {
                    busy = true
                    failed = false
                    scope.launch {
                        try {
                            if (playlistId != null) {
                                if (offerUnlisted) {
                                    editCollaboration(playlistId, JSONObject()
                                        .put("action", "ACTION_SET_PLAYLIST_PRIVACY")
                                        .put("playlistPrivacy", "UNLISTED"))
                                    offerUnlisted = false
                                } else {
                                    val response = editCollaboration(
                                        playlistId, JSONObject().put("action", "ACTION_CREATE_COLLABORATION_INVITE_LINK"),
                                    )
                                    val link = response.getString("collaborationInviteLink")
                                    check(playlistCollaborationInvite(link)?.playlistId == playlistId.removePrefix("VL"))
                                    context.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("WeBoss", link))
                                    Toast.makeText(context, R.string.playlist_collaboration_copied, Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                            } else if (invitation != null) {
                                editCollaboration(invitation.playlistId, JSONObject()
                                    .put("action", "ACTION_JOIN_COLLABORATION")
                                    .put("joinCollaborationToken", invitation.token))
                                PlaylistChanges.notifyChanged(invitation.playlistId)
                                onDismiss()
                                onJoined(invitation.playlistId)
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            failed = true
                            if (inviting && !offerUnlisted && error is CollaborationRejected && error.statusCode == 400) {
                                offerUnlisted = true
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(stringResource(when {
                    offerUnlisted -> R.string.playlist_collaboration_unlisted
                    inviting -> R.string.playlist_collaboration_create
                    else -> R.string.playlist_collaboration_join
                }))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(android.R.string.cancel)) } },
    )
}
