package com.metrolist.android.friends

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.extensions.findActivity
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.wrappedStatisticsSnapshot
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.ListenTogetherRoomRole
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.compose.koinInject
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun rememberFriendsController(): FriendsController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val database: MusicDatabase = koinInject()
    val player = LocalPlayerConnection.current
    val api = remember(context) { FriendsApi.get(context) }
    val controller = remember(api, context, scope, database, player) {
        FriendsController(context, scope, api, database, player)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(controller, lifecycle) {
        api.restore()
        launch { api.account.collect(controller::onAccountChanged) }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                controller.refreshInForeground()
                delay(api.intervals.overviewMs)
            }
        }
    }
    return controller
}

class FriendsController internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: FriendsApi,
    private val database: MusicDatabase,
    private val player: PlayerConnection?,
) {
    val configured = api.configured
    var sessionActive by mutableStateOf(false)
        private set
    var overview by mutableStateOf<FriendsOverview?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var foundProfile by mutableStateOf<FriendsProfile?>(null)
        private set
    var preview by mutableStateOf<FriendsWrapped?>(null)
        private set
    var viewedWrapped by mutableStateOf<FriendsWrapped?>(null)
        private set
    var overviewStale by mutableStateOf(false)
        private set

    internal var access by mutableStateOf<FriendsAccess?>(null)
        private set

    private var account: String? = null
    private var viewedId: String? = null
    private var requestSerial = 0L
    private val avatarCache = LruCache<String, Bitmap>(40)

    internal fun onAccountChanged(id: String?) {
        if (id == account) return
        account = id
        avatarCache.evictAll()
        sessionActive = id != null
        overview = null
        access = null
        error = null
        ++requestSerial
        overviewStale = false
        foundProfile = null
        clearWrapped()
        notice = null
        if (id != null) scope.launch { refreshInForeground() }
    }

    fun clearError() { error = null }
    fun clearNotice() { notice = null }
    fun clearLookup() { foundProfile = null }
    fun clearWrapped() {
        viewedId = null
        viewedWrapped = null
        preview = null
    }

    fun signIn() = perform {
        api.signIn(context.findActivity() ?: throw FriendsFailure("login_failed"))
    }

    fun signOut() = perform {
        runIgnoringFailure { api.action("presence", buildJsonObject { put("online", false) }, account) }
        api.signOut()
        onAccountChanged(null)
    }

    fun refresh() = perform { refreshOverview(checkAccess = true) }

    internal fun requestAccess() = perform {
        val current = account ?: return@perform
        api.action("access_request", asAccount = current)
        if (current == account) refreshOverview(checkAccess = true)
    }

    internal fun redeemAccessCode(code: String) = perform {
        val current = account ?: return@perform
        val result = api.action("access_redeem", buildJsonObject { put("code", code.trim()) }, current)
        if (current != account) return@perform
        val reason = result.jsonObject["error"]?.jsonPrimitive?.contentOrNull
        if (reason != null) throw FriendsFailure(reason)
        refreshOverview(checkAccess = true)
    }

    internal suspend fun refreshInForeground() {
        val current = account ?: return
        if (busy) return
        val awaitingInitialData = access == null || (access?.state == "admitted" && overview == null)
        val previousError = error
        val serial = requestSerial + 1
        try {
            refreshOverview()
            if (current == account && serial == requestSerial && !busy && awaitingInitialData && error == previousError) {
                error = null
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            if (current != account || serial != requestSerial || busy) return
            overviewStale = true
            if (awaitingInitialData) error = (failure as? FriendsFailure)?.reason ?: "friends_request_failed"
        }
    }

    fun saveProfile(name: String, wrappedVisible: Boolean? = null) = perform {
        val saved = api.action("save_profile", buildJsonObject {
            put("name", name.trim())
            if (wrappedVisible == false) put("wrappedVisible", false)
        })
        val profile = friendsJson.decodeFromJsonElement(FriendsProfile.serializer(), saved)
        overview = overview?.copy(me = profile) ?: FriendsOverview(profile, emptyList(), emptyList(), emptyList(), emptyList())
        notice = "profile_saved"
        refreshAfterChange()
    }

    fun savePrivacy(wrappedVisible: Boolean? = null, liveTrackVisible: Boolean? = null) = perform {
        val current = account ?: return@perform
        val saved = api.action("save_privacy", buildJsonObject {
            wrappedVisible?.let { put("wrappedVisible", it) }
            liveTrackVisible?.let { put("liveTrackVisible", it) }
        }, asAccount = current)
        if (account != current) return@perform
        val profile = friendsJson.decodeFromJsonElement(FriendsProfile.serializer(), saved)
        ++requestSerial
        overview = overview?.copy(me = profile)
        refreshAfterChange()
    }

    fun saveAvatar(uri: Uri?) = perform {
        val jpeg = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) { encodeFriendsAvatar(context.contentResolver, uri) }
                ?: throw FriendsFailure("invalid_avatar")
        }
        val saved = api.action("save_avatar", buildJsonObject { put("image", jpeg) })
        val profile = friendsJson.decodeFromJsonElement(FriendsProfile.serializer(), saved)
        if (jpeg != null) cacheAvatar(profile, jpeg)
        ++requestSerial
        overview = overview?.copy(me = profile)
        notice = "profile_saved"
        refreshAfterChange()
    }

    internal suspend fun loadAvatar(profile: FriendsProfile): Bitmap? {
        val revision = profile.avatarRevision ?: return null
        val current = account ?: return null
        val key = "$current:$revision"
        avatarCache.get(key)?.let { return it }
        return try {
            val result = api.action("avatar", buildJsonObject {
                put("id", profile.id)
                put("revision", revision)
            }, current).jsonPrimitive.contentOrNull
            if (result == null || current != account) null else cacheAvatar(profile, result)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun cacheAvatar(profile: FriendsProfile, jpeg: String): Bitmap? {
        val revision = profile.avatarRevision ?: return null
        val current = account ?: return null
        val bitmap = withContext(Dispatchers.Default) {
            val bytes = Base64.decode(jpeg, Base64.NO_WRAP)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..256 || bounds.outHeight !in 1..256) return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        if (bitmap == null || current != account) return null
        avatarCache.put("$current:$revision", bitmap)
        return bitmap
    }

    fun lookup(id: String) = perform {
        foundProfile = null
        val result = api.action("profile", idPayload(id))
        if (result == JsonNull) throw FriendsFailure("friend_not_found")
        foundProfile = friendsJson.decodeFromJsonElement(FriendsProfile.serializer(), result)
    }

    fun request(id: String) = friendAction("request", id, "request_sent")
    fun accept(id: String) = friendAction("accept", id)
    fun reject(id: String) = friendAction("reject", id)
    fun cancel(id: String) = friendAction("cancel", id)
    fun remove(id: String) = friendAction("remove", id)
    fun dismissRoom(id: String) = friendAction("dismiss_room", id)

    private fun friendAction(action: String, id: String, confirmation: String? = null) = perform {
        api.action(action, idPayload(id))
        if (action == "request") foundProfile = null
        notice = confirmation
        refreshAfterChange()
    }

    fun loadWrapped(id: String) = perform {
        viewedWrapped = null
        viewedId = id
        val result = api.action("wrapped", idPayload(id))
        if (result == JsonNull) throw FriendsFailure("wrapped_unavailable")
        if (viewedId == id) viewedWrapped = friendsJson.decodeFromJsonElement(FriendsWrapped.serializer(), result)
    }

    fun prepareWrapped() = perform {
        preview = null
        val zone = ZoneId.systemDefault()
        val year = LocalDate.now(zone).year
        val start = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = System.currentTimeMillis()
        val lastFmUser = Settings.shared.lastFmUsername.takeIf {
            it.isNotBlank() && Settings.shared.lastFmSession.isNotBlank() && !Settings.shared.lastFmSessionExpired
        }
        val listens = if (lastFmUser == null) emptyList() else withTimeout(20_000) {
            LastFM.getListeningHistory(GlobalYouTube.client, lastFmUser, start, end).getOrThrow()
        }
        val snapshot = database.wrappedStatisticsSnapshot(start, end, listens)
        if (snapshot.totals.playCount == 0 && snapshot.songs.isEmpty()) throw FriendsFailure("wrapped_empty")
        preview = FriendsWrapped(
            year = year,
            minutes = snapshot.totals.playTimeMs / 60_000,
            artists = snapshot.artists.take(5).map { it.name.take(160) },
            tracks = snapshot.songs.take(5).map { it.title.take(160) },
        )
    }

    fun publishWrapped() = perform {
        val summary = preview ?: throw FriendsFailure("wrapped_unavailable")
        api.action("publish_wrapped", buildJsonObject {
            put("summary", friendsJson.encodeToJsonElement(FriendsWrapped.serializer(), summary))
        })
        overview = overview?.let { it.copy(me = it.me?.copy(wrappedVisible = true, wrappedSaved = true)) }
        preview = null
        notice = "wrapped_published"
        refreshAfterChange()
    }

    fun inviteToRoom(id: String) = perform {
        val me = overview?.me ?: throw FriendsFailure("profile_required")
        val manager = roomManager()
        val room = manager.roomState.value ?: run {
            if (!manager.createRoom(overrideUsername = me.name)) throw FriendsFailure("room_unavailable")
            withTimeout(25_000) {
                combine(manager.roomState, manager.roomRequestPending) { state, pending -> state to pending }
                    .first { (state, pending) -> state != null || !pending }.first
            } ?: throw FriendsFailure("room_unavailable")
        }
        if (manager.role.value != ListenTogetherRoomRole.HOST) throw FriendsFailure("room_host_only")
        api.action("invite_room", buildJsonObject {
            put("id", id)
            put("roomCode", room.roomCode)
            put("serverUrl", manager.serverUrl.value)
        })
        notice = "room_invited"
    }

    fun joinRoom(invite: FriendsRoomInvite, onJoined: () -> Unit) = perform {
        val me = overview?.me ?: throw FriendsFailure("profile_required")
        val manager = roomManager()
        if (manager.serverUrl.value != invite.serverUrl) throw FriendsFailure("room_server_mismatch")
        if (manager.roomState.value?.roomCode != invite.roomCode) {
            if (!manager.joinRoom(invite.roomCode, overrideUsername = me.name)) throw FriendsFailure("room_unavailable")
        }
        onJoined()
        // A join request may still need host approval. Keep the invite available for a retry.
    }

    private fun roomManager(): ListenTogetherManager {
        if (!Settings.shared.listenTogetherEnabled) throw FriendsFailure("room_disabled")
        return AndroidListenTogetherManager.initialize(context, player ?: throw FriendsFailure("room_unavailable"))
    }

    private fun perform(block: suspend () -> Unit) {
        if (!configured || busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                block()
            } catch (_: GetCredentialCancellationException) {
                // Closing Google's picker leaves the screen in its previous state.
            } catch (_: TimeoutCancellationException) {
                error = "friends_timeout"
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: FriendsFailure) {
                error = failure.reason
            } catch (_: Exception) {
                error = "friends_request_failed"
            } finally {
                busy = false
            }
        }
    }

    private suspend fun refreshAfterChange() {
        try {
            refreshOverview()
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            overviewStale = true
        }
    }

    private suspend fun refreshOverview(checkAccess: Boolean = false) {
        try {
            loadOverview(checkAccess)
        } catch (failure: FriendsFailure) {
            if (!checkAccess && failure.reason == "friends_access_required") loadOverview(checkAccess = true)
            else throw failure
        }
    }

    private suspend fun loadOverview(checkAccess: Boolean) {
        val current = account ?: return
        val serial = ++requestSerial
        val currentAccess = if (checkAccess || access?.state != "admitted") {
            val result = api.action("access_status", asAccount = current)
            friendsJson.decodeFromJsonElement(FriendsAccess.serializer(), result)
        } else {
            access ?: return
        }
        if (current != account || serial != requestSerial) return
        access = currentAccess
        if (currentAccess.state != "admitted") {
            overview = null
            overviewStale = false
            foundProfile = null
            clearWrapped()
            return
        }
        val result = api.action("overview", asAccount = current)
        if (current != account || serial != requestSerial) return
        val latest = friendsJson.decodeFromJsonElement(FriendsOverview.serializer(), result)
        overview = latest
        overviewStale = false
        if (viewedId != null && latest.friends.none { it.id == viewedId && it.wrappedVisible }) {
            viewedId = null
            viewedWrapped = null
        }
    }

    private fun idPayload(id: String) = buildJsonObject { put("id", id) }
}

@Composable
fun FriendsPresenceEffect(playerConnection: PlayerConnection) {
    val context = LocalContext.current
    val api = remember(context) { FriendsApi.get(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(api, playerConnection, lifecycle) {
        if (!api.configured) return@LaunchedEffect
        api.restore()
        var heartbeat: Job? = null
        combine(api.account, lifecycle.currentStateFlow, playerConnection.isPlaying, playerConnection.currentSong) {
            account, state, playing, song ->
            val track = song?.takeIf { playing }?.let {
                FriendsTrack(
                    (it.customTitle ?: it.title).take(200),
                    (it.customArtist ?: it.artists.joinToString(", ") { artist -> artist.name }).take(200),
                )
            }
            Triple(account, playing || state.isAtLeast(Lifecycle.State.STARTED), track)
        }.collect { (account, online, track) ->
            heartbeat?.cancelAndJoin()
            if (account != null) heartbeat = launch {
                val body = buildJsonObject {
                    put("online", online)
                    put("track", track?.let { friendsJson.encodeToJsonElement(FriendsTrack.serializer(), it) } ?: JsonNull)
                }
                do {
                    runIgnoringFailure { api.action("presence", body, account) }
                    if (online) delay(api.intervals.presenceMs)
                } while (online)
            }
        }
    }
}

private suspend fun runIgnoringFailure(block: suspend () -> Unit) {
    try {
        block()
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        // Presence expires on the server if reading or writing it fails.
    }
}
