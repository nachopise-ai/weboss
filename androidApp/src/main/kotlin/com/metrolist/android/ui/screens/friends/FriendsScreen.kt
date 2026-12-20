package com.metrolist.android.ui.screens.friends

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.friends.FriendsController
import com.metrolist.android.friends.FriendsProfile
import com.metrolist.android.friends.FriendsWrapped
import com.metrolist.android.friends.friendsInviteLink
import com.metrolist.android.friends.parseFriendInvite
import com.metrolist.android.friends.rememberFriendsController
import com.metrolist.android.friends.rememberFriendsSharedPlaylists
import com.metrolist.android.ui.component.tabContentTopPadding
import com.metrolist.android.utils.copyToClipboard
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.friends_title
import com.metrolist.shared.generated.resources.friends_access_invalid
import com.metrolist.shared.generated.resources.friends_access_expired
import com.metrolist.shared.generated.resources.profile
import com.metrolist.shared.generated.resources.playlists
import com.metrolist.shared.generated.resources.friends_playlist_settings
import com.metrolist.shared.generated.resources.friends_change_photo
import com.metrolist.shared.generated.resources.friends_remove_photo
import com.metrolist.shared.generated.resources.friends_add
import com.metrolist.shared.generated.resources.friends_requests
import com.metrolist.shared.generated.resources.friends_requests_count
import com.metrolist.shared.generated.resources.friends_my_profile
import com.metrolist.shared.generated.resources.friends_profile_settings
import com.metrolist.shared.generated.resources.friends_privacy_settings
import com.metrolist.shared.generated.resources.friends_share_wrapped
import com.metrolist.shared.generated.resources.friends_share_live_track
import com.metrolist.shared.generated.resources.friends_share_live_track_hint
import com.metrolist.shared.generated.resources.friends_display_name
import com.metrolist.shared.generated.resources.friends_profile_id
import com.metrolist.shared.generated.resources.friends_copy_id
import com.metrolist.shared.generated.resources.friends_online
import com.metrolist.shared.generated.resources.friends_offline
import com.metrolist.shared.generated.resources.friends_status_unknown
import com.metrolist.shared.generated.resources.friends_now_playing
import com.metrolist.shared.generated.resources.friends_track_artist
import com.metrolist.shared.generated.resources.friends_send_request
import com.metrolist.shared.generated.resources.friends_search_id
import com.metrolist.shared.generated.resources.friends_id_input
import com.metrolist.shared.generated.resources.friends_show_qr
import com.metrolist.shared.generated.resources.friends_scan_qr
import com.metrolist.shared.generated.resources.friends_share_whatsapp
import com.metrolist.shared.generated.resources.friends_invitation_text
import com.metrolist.shared.generated.resources.friends_no_friends
import com.metrolist.shared.generated.resources.friends_received
import com.metrolist.shared.generated.resources.friends_sent
import com.metrolist.shared.generated.resources.friends_room_requests
import com.metrolist.shared.generated.resources.friends_no_requests
import com.metrolist.shared.generated.resources.friends_accept
import com.metrolist.shared.generated.resources.friends_reject
import com.metrolist.shared.generated.resources.friends_cancel_request
import com.metrolist.shared.generated.resources.friends_remove
import com.metrolist.shared.generated.resources.friends_remove_confirm
import com.metrolist.shared.generated.resources.friends_invite_room
import com.metrolist.shared.generated.resources.friends_room_message
import com.metrolist.shared.generated.resources.friends_join_room
import com.metrolist.shared.generated.resources.friends_wrapped_visible
import com.metrolist.shared.generated.resources.friends_wrapped_private
import com.metrolist.shared.generated.resources.friends_wrapped_publish
import com.metrolist.shared.generated.resources.friends_wrapped_view
import com.metrolist.shared.generated.resources.friends_wrapped_year
import com.metrolist.shared.generated.resources.friends_wrapped_minutes
import com.metrolist.shared.generated.resources.friends_wrapped_artists
import com.metrolist.shared.generated.resources.friends_wrapped_tracks
import com.metrolist.shared.generated.resources.friends_sign_in
import com.metrolist.shared.generated.resources.friends_sign_in_help
import com.metrolist.shared.generated.resources.friends_sign_out
import com.metrolist.shared.generated.resources.friends_unconfigured
import com.metrolist.shared.generated.resources.friends_error
import com.metrolist.shared.generated.resources.friends_error_not_found
import com.metrolist.shared.generated.resources.friends_error_invalid_id
import com.metrolist.shared.generated.resources.friends_qr_unavailable
import com.metrolist.shared.generated.resources.friends_retry
import com.metrolist.shared.generated.resources.friends_notice_request
import com.metrolist.shared.generated.resources.friends_notice_room
import com.metrolist.shared.generated.resources.friends_notice_wrapped
import com.metrolist.shared.generated.resources.friends_notice_profile
import com.metrolist.shared.generated.resources.friends_back
import com.metrolist.shared.generated.resources.friends_close
import com.metrolist.shared.generated.resources.friends_save
import com.metrolist.shared.generated.resources.friends_more
import com.metrolist.shared.generated.resources.friends_profile_required
import com.metrolist.shared.generated.resources.friends_room_unavailable
import com.metrolist.shared.generated.resources.friends_qr_hint
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.Color as ComposeColor

private enum class FriendsPage { List, Requests, Add, Settings, Profile, PlaylistSettings, FriendPlaylists, FriendPlaylist }

@Composable
fun FriendsScreen(
    invitedFriendId: String? = null,
    onInviteConsumed: () -> Unit = {},
    onOpenRoom: () -> Unit = {},
    insidePanel: Boolean = false,
) {
    val friends = rememberFriendsController()
    val sharedPlaylists = rememberFriendsSharedPlaylists()
    val overview = friends.overview
    val me = overview?.me
    var page by rememberSaveable { mutableStateOf(FriendsPage.List) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var typedId by rememberSaveable { mutableStateOf("") }
    var removalId by rememberSaveable { mutableStateOf<String?>(null) }
    var privacyExpanded by rememberSaveable(me?.id) { mutableStateOf(false) }

    fun goBack() {
        page = when (page) {
            FriendsPage.PlaylistSettings -> FriendsPage.Settings
            FriendsPage.FriendPlaylist -> FriendsPage.FriendPlaylists
            FriendsPage.FriendPlaylists -> FriendsPage.Profile
            else -> FriendsPage.List
        }
        sharedPlaylists.clearDetail()
        friends.clearError()
        friends.clearLookup()
        friends.clearWrapped()
    }

    BackHandler((page != FriendsPage.List || privacyExpanded) && friends.sessionActive) {
        if (page == FriendsPage.List) privacyExpanded = false else goBack()
    }

    LaunchedEffect(invitedFriendId, friends.sessionActive, me?.id) {
        if (invitedFriendId != null && friends.sessionActive && me != null) {
            typedId = invitedFriendId
            page = FriendsPage.Add
            onInviteConsumed()
            if (invitedFriendId != me.id) friends.lookup(invitedFriendId)
        }
    }

    val scroll = rememberScrollState()
    LaunchedEffect(page) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(
            start = if (insidePanel) 12.dp else 16.dp,
            top = if (insidePanel) 12.dp else tabContentTopPadding() + 12.dp,
            end = if (insidePanel) 12.dp else 16.dp,
            bottom = if (insidePanel) 18.dp else LocalMiniPlayerBottomInset.current + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (friends.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        FriendsFeedback(friends)
        when {
            !friends.configured -> Text(stringResource(Res.string.friends_unconfigured))
            !friends.sessionActive -> {
                Text(stringResource(Res.string.friends_sign_in_help))
                Button(friends::signIn, enabled = !friends.busy) {
                    Text(stringResource(Res.string.friends_sign_in))
                }
            }

            friends.access?.state?.let { it != "admitted" } == true -> FriendsAccessGate(friends)

            overview == null -> {
                if (!friends.busy && friends.error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            me == null -> ProfileSettings(null, friends)
            page == FriendsPage.List -> {
                ProfileCard(
                    me,
                    friends,
                    onOpen = { page = FriendsPage.Settings },
                    actions = {
                        IconButton({ privacyExpanded = !privacyExpanded }) {
                            Icon(
                                MetrolistIcons.Outlined.Settings,
                                contentDescription = stringResource(Res.string.friends_privacy_settings),
                                tint = if (privacyExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    },
                    expandedContent = if (privacyExpanded) ({ FriendPrivacySettings(me, friends) }) else null,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ page = FriendsPage.Add }) { Text(stringResource(Res.string.friends_add)) }
                    val pending = overview.incoming.size + overview.roomInvites.size
                    OutlinedButton({ page = FriendsPage.Requests }) {
                        Text(
                            if (pending > 0) stringResource(Res.string.friends_requests_count, pending)
                            else stringResource(Res.string.friends_requests),
                        )
                    }
                }
                if (overview.friends.isEmpty()) Text(stringResource(Res.string.friends_no_friends))
                overview.friends.sortedByDescending { it.online && !friends.overviewStale }.forEach { profile ->
                    key(profile.id) {
                        ProfileCard(
                            profile,
                            friends,
                            onOpen = {
                                selectedId = profile.id
                                friends.clearWrapped()
                                page = FriendsPage.Profile
                            },
                            actions = {
                                if (insidePanel && profile.online && !friends.overviewStale) {
                                    IconButton({ friends.inviteToRoom(profile.id) }, enabled = !friends.busy) {
                                        Icon(
                                            MetrolistIcons.Outlined.Headphones,
                                            stringResource(Res.string.friends_invite_room),
                                            Modifier.size(20.dp),
                                        )
                                    }
                                }
                                FriendMenu(friends, profile) { removalId = profile.id }
                            },
                        )
                    }
                }
            }

            page == FriendsPage.Requests -> {
                PageHeading(stringResource(Res.string.friends_requests), ::goBack)
                Requests(friends, onOpenRoom)
            }

            page == FriendsPage.Add -> {
                PageHeading(stringResource(Res.string.friends_add), ::goBack)
                AddFriend(me, typedId, { typedId = it }, friends) { id ->
                    selectedId = id
                    friends.clearWrapped()
                    page = FriendsPage.Profile
                }
            }

            page == FriendsPage.Settings -> {
                PageHeading(stringResource(Res.string.friends_profile_settings), ::goBack)
                ProfileSettings(me, friends) {
                    sharedPlaylists.openSettings()
                    page = FriendsPage.PlaylistSettings
                }
            }

            page == FriendsPage.PlaylistSettings -> {
                PageHeading(stringResource(Res.string.friends_playlist_settings), ::goBack)
                FriendPlaylistSettings(sharedPlaylists)
            }

            page == FriendsPage.FriendPlaylists -> {
                PageHeading(stringResource(Res.string.playlists), ::goBack)
                FriendPlaylistList(sharedPlaylists) { id ->
                    sharedPlaylists.openPlaylist(id)
                    page = FriendsPage.FriendPlaylist
                }
            }

            page == FriendsPage.FriendPlaylist -> {
                PageHeading(sharedPlaylists.detail?.name ?: stringResource(Res.string.playlists), ::goBack)
                FriendPlaylistDetail(sharedPlaylists)
            }

            page == FriendsPage.Profile -> {
                val friend = overview.friends.firstOrNull { it.id == selectedId }
                PageHeading(friend?.name.orEmpty(), ::goBack)
                if (friend == null) {
                    Text(stringResource(Res.string.friends_error_not_found))
                } else {
                    ProfileCard(friend, friends, actions = { FriendMenu(friends, friend) { removalId = friend.id } })
                    ProfileAction(
                        label = stringResource(Res.string.friends_invite_room),
                        enabled = !friends.busy,
                        onClick = { friends.inviteToRoom(friend.id) },
                    )
                    ProfileAction(
                        label = stringResource(Res.string.playlists),
                        enabled = !sharedPlaylists.busy,
                        onClick = {
                            sharedPlaylists.openFriend(friend.id)
                            page = FriendsPage.FriendPlaylists
                        },
                    )
                    if (friend.wrappedVisible) {
                        ProfileAction(
                            label = stringResource(Res.string.friends_wrapped_view),
                            enabled = !friends.busy && !friends.overviewStale,
                            onClick = { friends.loadWrapped(friend.id) },
                        )
                        if (friends.error == null && !friends.overviewStale) {
                            friends.viewedWrapped?.let { WrappedDialog(it, friends.busy, friends::clearWrapped) }
                        }
                    }
                }
            }
        }
    }
    overview?.friends?.firstOrNull { it.id == removalId }?.let { profile ->
        AlertDialog(
            onDismissRequest = { removalId = null },
            title = { Text(stringResource(Res.string.friends_remove)) },
            text = { Text(stringResource(Res.string.friends_remove_confirm, profile.name)) },
            confirmButton = {
                TextButton({
                    if (page == FriendsPage.Profile) goBack()
                    friends.remove(profile.id)
                    removalId = null
                }, enabled = !friends.busy) { Text(stringResource(Res.string.friends_remove)) }
            },
            dismissButton = { TextButton({ removalId = null }) { Text(stringResource(Res.string.friends_back)) } },
        )
    }
    friends.preview?.let { WrappedDialog(it, friends.busy, friends::clearWrapped, friends::publishWrapped) }
}

@Composable
private fun FriendsFeedback(friends: FriendsController) {
    friends.error?.let { code ->
        val text = when (code) {
            "invalid_code" -> Res.string.friends_access_invalid
            "rate_limited" -> Res.string.friends_access_expired
            "friend_not_found", "profile_not_found" -> Res.string.friends_error_not_found
            "room_unavailable", "room_expired", "room_server_mismatch" -> Res.string.friends_room_unavailable
            else -> Res.string.friends_error
        }
        Text(stringResource(text), color = MaterialTheme.colorScheme.error)
        TextButton(friends::refresh, enabled = !friends.busy) { Text(stringResource(Res.string.friends_retry)) }
    }
    val notice = when (friends.notice) {
        "request_sent" -> Res.string.friends_notice_request
        "room_invited" -> Res.string.friends_notice_room
        "wrapped_published" -> Res.string.friends_notice_wrapped
        "profile_saved" -> Res.string.friends_notice_profile
        else -> null
    }
    val context = LocalContext.current
    val message = notice?.let { stringResource(it) }
    LaunchedEffect(message) {
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            friends.clearNotice()
        }
    }
}

@Composable
private fun Requests(friends: FriendsController, onOpenRoom: () -> Unit) {
    val overview = friends.overview ?: return
    if (overview.incoming.isEmpty() && overview.outgoing.isEmpty() && overview.roomInvites.isEmpty()) {
        Text(stringResource(Res.string.friends_no_requests))
    }
    if (overview.incoming.isNotEmpty()) SectionTitle(stringResource(Res.string.friends_received))
    overview.incoming.forEach { friend ->
        RequestCard(friend.name) {
            Button({ friends.accept(friend.id) }, enabled = !friends.busy) {
                Text(stringResource(Res.string.friends_accept))
            }
            TextButton({ friends.reject(friend.id) }, enabled = !friends.busy) {
                Text(stringResource(Res.string.friends_reject))
            }
        }
    }
    if (overview.outgoing.isNotEmpty()) SectionTitle(stringResource(Res.string.friends_sent))
    overview.outgoing.forEach { friend ->
        RequestCard(friend.name) {
            TextButton({ friends.cancel(friend.id) }, enabled = !friends.busy) {
                Text(stringResource(Res.string.friends_cancel_request))
            }
        }
    }
    if (overview.roomInvites.isNotEmpty()) SectionTitle(stringResource(Res.string.friends_room_requests))
    overview.roomInvites.forEach { invite ->
        RequestCard(stringResource(Res.string.friends_room_message, invite.from.name)) {
            Button({ friends.joinRoom(invite, onOpenRoom) }, enabled = !friends.busy) {
                Text(stringResource(Res.string.friends_join_room))
            }
            TextButton({ friends.dismissRoom(invite.id) }, enabled = !friends.busy) {
                Text(stringResource(Res.string.friends_reject))
            }
        }
    }
}

@Composable
private fun AddFriend(
    me: FriendsProfile,
    id: String,
    onIdChanged: (String) -> Unit,
    friends: FriendsController,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    var qrVisible by rememberSaveable { mutableStateOf(false) }
    var scanInvalid by rememberSaveable { mutableStateOf(false) }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { code ->
            val parsedId = parseFriendInvite(code)?.takeUnless { it == me.id }
            scanInvalid = parsedId == null
            if (parsedId != null) {
                onIdChanged(parsedId)
                friends.lookup(parsedId)
            }
        }
    }
    val link = friendsInviteLink(me.id)
    val invite = stringResource(
        Res.string.friends_invitation_text,
        me.id,
        if (link.isBlank()) "" else "\n$link",
    )
    CopyId(me.id)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ qrVisible = true }, enabled = link.isNotBlank()) {
            Text(stringResource(Res.string.friends_show_qr))
        }
        val prompt = stringResource(Res.string.friends_scan_qr)
        OutlinedButton({
            scan.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(prompt)
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        }) { Text(prompt) }
        OutlinedButton({
            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, invite)
            if (!context.startActivitySafely(Intent(share).setPackage("com.whatsapp"))) {
                context.startActivitySafely(Intent.createChooser(share, null))
            }
        }) { Text(stringResource(Res.string.friends_share_whatsapp)) }
    }
    if (scanInvalid) Text(stringResource(Res.string.friends_error_invalid_id), color = MaterialTheme.colorScheme.error)
    OutlinedTextField(
        value = id,
        onValueChange = { input ->
            onIdChanged(input.filter { it in '0'..'9' }.take(10))
            friends.clearLookup()
            friends.clearError()
            scanInvalid = false
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(Res.string.friends_id_input)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
    )
    Button({ friends.lookup(id) }, enabled = !friends.busy && id.length == 10 && id != me.id) {
        Text(stringResource(Res.string.friends_search_id))
    }
    val overview = friends.overview
    friends.foundProfile?.takeIf { it.id == id && it.id != me.id }?.let { found ->
        RequestCard(found.name) {
            when {
                overview?.friends?.any { it.id == found.id } == true -> {
                    ProfileAction(
                        label = stringResource(Res.string.profile),
                        enabled = true,
                        onClick = { onOpen(found.id) },
                    )
                }

                overview?.incoming?.any { it.id == found.id } == true -> {
                    Button({ friends.accept(found.id) }, enabled = !friends.busy) { Text(stringResource(Res.string.friends_accept)) }
                }

                overview?.outgoing?.any { it.id == found.id } == true -> {
                    TextButton({ friends.cancel(found.id) }, enabled = !friends.busy) {
                        Text(stringResource(Res.string.friends_cancel_request))
                    }
                }

                else -> Button({ friends.request(found.id) }, enabled = !friends.busy) {
                    Text(stringResource(Res.string.friends_send_request))
                }
            }
        }
    }
    if (qrVisible && link.isNotBlank()) FriendQr(link, me.id, onDismiss = { qrVisible = false })
}

@Composable
internal fun ProfileAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = colors.surfaceContainerLow,
        contentColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun ProfileSettings(
    me: FriendsProfile?,
    friends: FriendsController,
    onPlaylistSettings: () -> Unit = {},
) {
    var name by rememberSaveable(me?.id, me?.name) { mutableStateOf(me?.name.orEmpty()) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) friends.saveAvatar(uri)
    }
    CardContent {
        SectionTitle(stringResource(Res.string.friends_my_profile))
        if (me == null) Text(stringResource(Res.string.friends_profile_required))
        if (me != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(me, friends)
                TextButton({ imagePicker.launch("image/*") }, enabled = !friends.busy) {
                    Text(stringResource(Res.string.friends_change_photo))
                }
            }
            if (me.avatarRevision != null) {
                TextButton({ friends.saveAvatar(null) }, enabled = !friends.busy) {
                    Text(stringResource(Res.string.friends_remove_photo))
                }
            }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(Res.string.friends_display_name)) },
            singleLine = true,
        )
        Button(
            { friends.saveProfile(name.trim()) },
            enabled = !friends.busy && name.trim().isNotEmpty() && name.trim() != me?.name,
        ) { Text(stringResource(Res.string.friends_save)) }
        if (me != null) {
            CopyId(me.id)
            ProfileAction(
                label = stringResource(Res.string.friends_playlist_settings),
                enabled = !friends.busy,
                onClick = onPlaylistSettings,
            )
            TextButton(friends::signOut, enabled = !friends.busy) { Text(stringResource(Res.string.friends_sign_out)) }
        }
    }
}

@Composable
private fun CopyId(id: String) {
    val context = LocalContext.current
    val label = stringResource(Res.string.friends_copy_id)
    val copied = stringResource(Res.string.copied)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.friends_profile_id, id), modifier = Modifier.weight(1f))
        TextButton({ context.copyToClipboard(label, id, copied) }) { Text(label) }
    }
}

@Composable
private fun ProfileCard(
    profile: FriendsProfile,
    friends: FriendsController,
    onOpen: (() -> Unit)? = null,
    actions: @Composable (() -> Unit)? = null,
    expandedContent: @Composable (() -> Unit)? = null,
) {
    val stale = friends.overviewStale
    CardContent {
        Row(
            Modifier.fillMaxWidth().then(if (onOpen == null) Modifier else Modifier.clickable(onClick = onOpen)),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfileAvatar(profile, friends)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    profile.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    stale -> Res.string.friends_status_unknown
                    profile.online -> Res.string.friends_online
                    else -> Res.string.friends_offline
                }
                Text(
                    stringResource(status),
                    color = if (profile.online && !stale) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                profile.track?.takeIf { profile.online && !stale }?.let { track ->
                    val name = if (track.artist.isBlank()) track.title
                    else stringResource(Res.string.friends_track_artist, track.title, track.artist)
                    Text(
                        stringResource(Res.string.friends_now_playing, name),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (actions != null) Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        if (expandedContent != null) {
            HorizontalDivider()
            expandedContent()
        }
    }
}

@Composable
private fun FriendPrivacySettings(me: FriendsProfile, friends: FriendsController) {
    PrivacySwitch(
        title = stringResource(Res.string.friends_share_wrapped),
        summary = stringResource(if (me.wrappedVisible) Res.string.friends_wrapped_visible else Res.string.friends_wrapped_private),
        checked = me.wrappedVisible,
        enabled = !friends.busy,
    ) { visible ->
        when {
            visible && !me.wrappedSaved -> friends.prepareWrapped()
            me.liveTrackVisible == null -> friends.saveProfile(me.name, wrappedVisible = false)
            else -> friends.savePrivacy(wrappedVisible = visible)
        }
    }
    PrivacySwitch(
        title = stringResource(Res.string.friends_share_live_track),
        summary = stringResource(Res.string.friends_share_live_track_hint),
        checked = me.liveTrackVisible != false,
        enabled = !friends.busy && me.liveTrackVisible != null,
        onCheckedChange = { friends.savePrivacy(liveTrackVisible = it) },
    )
}

@Composable
private fun PrivacySwitch(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ProfileAvatar(profile: FriendsProfile, friends: FriendsController) {
    val picture by produceState<Bitmap?>(null, profile.id, profile.avatarRevision) {
        value = null
        value = friends.loadAvatar(profile)
    }
    Box(Modifier.size(40.dp)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = picture
            if (bitmap == null) {
                Text(profile.name.take(1).uppercase(), color = MaterialTheme.colorScheme.onSecondaryContainer)
            } else {
                Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        if (profile.online && !friends.overviewStale) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface).padding(2.dp)
                    .clip(CircleShape).background(ComposeColor(0xFF67DE9A)),
            )
        }
    }
}

@Composable
private fun FriendMenu(friends: FriendsController, profile: FriendsProfile, onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton({ expanded = true }, enabled = !friends.busy) {
            Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.friends_more))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.friends_invite_room)) },
                onClick = {
                    expanded = false
                    friends.inviteToRoom(profile.id)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.friends_remove)) },
                onClick = {
                    expanded = false
                    onRemove()
                },
            )
        }
    }
}

@Composable
private fun CardContent(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ElevatedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun RequestCard(title: String, actions: @Composable () -> Unit) {
    CardContent {
        SectionTitle(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

@Composable
private fun PageHeading(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) {
            Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.friends_back))
        }
        SectionTitle(title)
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun WrappedDialog(
    wrapped: FriendsWrapped,
    busy: Boolean,
    onDismiss: () -> Unit,
    onPublish: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.friends_wrapped_year, wrapped.year)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(Res.string.friends_wrapped_minutes, wrapped.minutes), style = MaterialTheme.typography.titleLarge)
                if (wrapped.artists.isNotEmpty()) {
                    SectionTitle(stringResource(Res.string.friends_wrapped_artists))
                    wrapped.artists.forEach { Text(it) }
                }
                if (wrapped.tracks.isNotEmpty()) {
                    SectionTitle(stringResource(Res.string.friends_wrapped_tracks))
                    wrapped.tracks.forEach { Text(it) }
                }
            }
        },
        confirmButton = {
            if (onPublish == null) {
                TextButton(onDismiss) { Text(stringResource(Res.string.friends_close)) }
            } else {
                Button(onPublish, enabled = !busy) { Text(stringResource(Res.string.friends_wrapped_publish)) }
            }
        },
        dismissButton = {
            if (onPublish != null) TextButton(onDismiss) { Text(stringResource(Res.string.friends_close)) }
        },
    )
}

@Composable
private fun FriendQr(link: String, id: String, onDismiss: () -> Unit) {
    val bitmap = remember(link) {
        runCatching {
            val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 400, 400)
            val pixels = IntArray(matrix.width * matrix.height) { index ->
                if (matrix[index % matrix.width, index / matrix.width]) Color.BLACK else Color.WHITE
            }
            Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.friends_show_qr)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bitmap != null) {
                    Image(bitmap, contentDescription = stringResource(Res.string.friends_show_qr), modifier = Modifier.size(220.dp))
                    Text(stringResource(Res.string.friends_qr_hint))
                } else {
                    Text(stringResource(Res.string.friends_qr_unavailable))
                }
                CopyId(id)
            }
        },
        confirmButton = {
            TextButton(onDismiss) { Text(stringResource(Res.string.friends_close)) }
        },
    )
}
