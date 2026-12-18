/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.api.lastfm.LastFmLoginFailure
import com.metrolist.shared.api.lastfm.lastFmLoginFailure
import com.metrolist.shared.api.listenbrainz.ListenBrainz
import com.metrolist.shared.discord.DiscordActivity
import com.metrolist.shared.discord.DiscordActivityBuilder
import com.metrolist.shared.discord.DiscordAuthSession
import com.metrolist.shared.discord.DiscordDefaults
import com.metrolist.shared.discord.DiscordPlaybackUpdate
import com.metrolist.shared.discord.discordPlaybackTimestamps
import com.metrolist.shared.discord.resolveDiscordButtonLabel
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.scrobble.ScrobbleProvider
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.icons.MetrolistIconsBrand
import com.metrolist.shared.ui.mobile.MobileListenTogetherScreen
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.utils.MetrolistClock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

data class SharedIntegrationsHost(
    val platform: SettingsPlatform,
    val onClose: () -> Unit,
    val bottomContentPadding: Dp = 0.dp,
    val initialPage: SettingsPageId? = null,
    val discordLoginInProgress: Boolean = false,
    val playback: IntegrationPlaybackState? = null,
    val playbackPosition: StateFlow<Long>? = null,
    val currentPositionMs: () -> Long = { playback?.positionMs ?: 0L },
    val onStartDiscordLogin: (DiscordAuthSession) -> Unit,
    val onDiscordSettingsChanged: () -> Unit = {},
    val deviceConnect: DeviceConnectSettingsHost? = null,
    val listenTogetherManager: ListenTogetherManager? = null,
    val onOpenListenTogether: (() -> Unit)? = null,
    val onOpenUrl: (String) -> Unit = {},
    val onCopyText: (String, String) -> Unit = { _, _ -> },
    val onShareText: ((String) -> Unit)? = null,
    val onMessage: (String) -> Unit = {},
    val carLightsSettings: List<SettingsGroupRegistration>? = null,
)

data class IntegrationPlaybackState(
    val song: SongItem,
    val artworkUrl: String? = null,
    val artistArtworkUrl: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1f,
)

private enum class ScrobbleLoginProvider {
    LAST_FM,
    LISTEN_BRAINZ,
}

@Composable
fun SharedIntegrationsScreen(
    host: SharedIntegrationsHost,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var accountRevision by remember { mutableIntStateOf(0) }
    var loginProvider by remember { mutableStateOf<ScrobbleLoginProvider?>(null) }

    var showListenTogether by remember { mutableStateOf(host.initialPage == SettingsPageId.LISTEN_TOGETHER) }
    if (showListenTogether && host.listenTogetherManager != null) {
        NavigationBackHandler(onBack = { showListenTogether = false })
        MobileListenTogetherScreen(
            manager = host.listenTogetherManager,
            onBack = { showListenTogether = false },
            onCopyText = host.onCopyText,
            onShareText = host.onShareText,
            onMessage = host.onMessage,
            bottomInset = host.bottomContentPadding,
            initialSettings = true,
        )
        return
    }

    val settingsHost =
        SharedSettingsHost(
            platform = host.platform,
            onClose = host.onClose,
            title = stringResource(Res.string.integrations),
            bottomContentPadding = host.bottomContentPadding,
            initialPage = host.initialPage?.takeUnless { it == SettingsPageId.LISTEN_TOGETHER },
            singlePane = true,
            externalPages = setOf(SettingsPageId.LISTEN_TOGETHER),
            onOpenPage = { page ->
                when (page) {
                    SettingsPageId.LISTEN_TOGETHER -> host.onOpenListenTogether?.invoke() ?: run { showListenTogether = true }
                    else -> Unit
                }
            },
        )

    SharedSettingsRegistryScreen(
        host = settingsHost,
        modifier = modifier,
    ) { settingsRevision ->
        buildIntegrationsRegistry(
            host = host,
            revision = settingsRevision + accountRevision,
            onOpenLogin = { loginProvider = it },
            onDisconnectScrobble = { provider ->
                scope.launch {
                    ScrobbleSessions.disconnect(provider)
                    accountRevision++
                }
            },
        )
    }

    PopupContent(loginProvider) { provider ->
        ScrobbleLoginDialog(
            provider = provider,
            onOpenUrl = host.onOpenUrl,
            onDismiss = { loginProvider = null },
            onConnected = {
                loginProvider = null
                accountRevision++
            },
        )
    }
}

@Composable
private fun buildIntegrationsRegistry(
    host: SharedIntegrationsHost,
    @Suppress("UNUSED_PARAMETER") revision: Int,
    onOpenLogin: (ScrobbleLoginProvider) -> Unit,
    onDisconnectScrobble: (ScrobbleProvider) -> Unit,
): SettingsUiRegistry {
    val settings = Settings.shared
    val builder = SettingsUiRegistryBuilder()
    val lastFmAccount = ScrobbleSessions.lastFmAccount.collectAsState().value
    val listenBrainzAccount = ScrobbleSessions.listenBrainzAccount.collectAsState().value

    builder.page(
        id = SettingsPageId.LAST_FM,
        title = stringResource(Res.string.brand_lastfm),
        subtitle =
            settingsPageSubtitle(
                stringResource(Res.string.settings_lastfm_overview),
                integrationStatus(settings.lastFmEnabled, lastFmAccount?.account, requiresAccount = true),
            ),
        icon = MetrolistIconsBrand.LastFm,
        tone = SettingsTone.ROSE,
    ) {
        group("lastFmMaster", "") {
            mainSwitch(
                id = "lastFmEnabled",
                title = stringResource(Res.string.scrobble_enable),
                checked = settings.lastFmEnabled,
                description = stringResource(Res.string.lastfm_enable_description),
            ) { settings.lastFmEnabled = it }
        }
        group("lastFmAccount", stringResource(Res.string.account), enabled = settings.lastFmEnabled) {
            if (lastFmAccount == null) {
                action(
                    id = "lastFmLogin",
                    title = stringResource(Res.string.lastfm_connect_account),
                    description = stringResource(Res.string.lastfm_connect_description),
                ) { onOpenLogin(ScrobbleLoginProvider.LAST_FM) }
            } else {
                if (settings.lastFmSessionExpired) {
                    action(
                        id = "lastFmReauth",
                        title = stringResource(Res.string.lastfm_session_expired),
                        description = stringResource(Res.string.lastfm_session_expired_description),
                    ) { onOpenLogin(ScrobbleLoginProvider.LAST_FM) }
                }
                action(
                    id = "lastFmLogout",
                    title = stringResource(Res.string.lastfm_logged_in_as, lastFmAccount.account),
                    description = stringResource(Res.string.scrobble_tap_to_disconnect),
                    valueLabel = stringResource(Res.string.logout),
                    confirmationMessage = stringResource(Res.string.account_logout_confirm),
                ) { onDisconnectScrobble(ScrobbleProvider.LAST_FM) }
            }
        }
        group(
            "lastFmScrobbling",
            stringResource(Res.string.settings),
            enabled = settings.lastFmEnabled && lastFmAccount != null,
        ) {
            switch(
                id = "lastFmNowPlaying",
                title = stringResource(Res.string.scrobble_now_playing),
                description = stringResource(Res.string.lastfm_now_playing_description),
                checked = settings.lastFmUseNowPlaying,
                enabled = settings.lastFmEnabled && lastFmAccount != null,
            ) { settings.lastFmUseNowPlaying = it }
        }
        group(
            "lastFmSensitivity",
            stringResource(Res.string.advanced),
            enabled =
                settings.lastFmEnabled && lastFmAccount != null,
        ) {
            slider(
                id = "lastFmDelay",
                title = stringResource(Res.string.scrobble_delay),
                description = stringResource(Res.string.scrobble_delay_description),
                valueLabel =
                    stringResource(
                        Res.string.lastfm_scrobble_percentage,
                        (settings.lastFmDelayPercent * 100).roundToInt(),
                        stringResource(Res.string.percent_symbol),
                    ),
                value = settings.lastFmDelayPercent,
                range = 0.1f..1f,
                steps = 89,
                enabled = settings.lastFmEnabled && lastFmAccount != null,
                valueFormatter = {
                    stringResource(
                        Res.string.lastfm_scrobble_percentage,
                        (it * 100).roundToInt(),
                        stringResource(Res.string.percent_symbol),
                    )
                },
            ) { settings.lastFmDelayPercent = it }
            slider(
                id = "lastFmMinDuration",
                title = stringResource(Res.string.minimum_song_duration),
                description = stringResource(Res.string.scrobble_min_duration_description),
                valueLabel = pluralStringResource(Res.plurals.seconds, settings.lastFmMinDuration, settings.lastFmMinDuration),
                value = settings.lastFmMinDuration.toFloat(),
                range = 10f..600f,
                steps = 589,
                enabled = settings.lastFmEnabled && lastFmAccount != null,
                valueFormatter = { pluralStringResource(Res.plurals.seconds, it.toInt(), it.toInt()) },
            ) { settings.lastFmMinDuration = it.toInt() }
            slider(
                id = "lastFmMaxDelay",
                title = stringResource(Res.string.scrobble_max_delay),
                description = stringResource(Res.string.scrobble_max_delay_description),
                valueLabel = pluralStringResource(Res.plurals.seconds, settings.lastFmMaxDelay, settings.lastFmMaxDelay),
                value = settings.lastFmMaxDelay.toFloat(),
                range = 30f..600f,
                steps = 569,
                enabled = settings.lastFmEnabled && lastFmAccount != null,
                valueFormatter = { pluralStringResource(Res.plurals.seconds, it.toInt(), it.toInt()) },
            ) { settings.lastFmMaxDelay = it.toInt() }
        }
    }

    builder.page(
        id = SettingsPageId.LISTEN_BRAINZ,
        title = stringResource(Res.string.brand_listenbrainz),
        subtitle =
            settingsPageSubtitle(
                stringResource(Res.string.settings_listenbrainz_overview),
                integrationStatus(settings.listenBrainzEnabled, listenBrainzAccount?.account, requiresAccount = true),
            ),
        icon = MetrolistIcons.Outlined.MusicNote,
        tone = SettingsTone.PURPLE,
    ) {
        group("listenBrainzMaster", "") {
            mainSwitch(
                id = "listenBrainzEnabled",
                title = stringResource(Res.string.scrobble_enable),
                checked = settings.listenBrainzEnabled,
                description = stringResource(Res.string.listenbrainz_enable_description),
            ) { settings.listenBrainzEnabled = it }
        }
        group("listenBrainzAccount", stringResource(Res.string.account), enabled = settings.listenBrainzEnabled) {
            if (listenBrainzAccount == null) {
                action(
                    id = "listenBrainzLogin",
                    title = stringResource(Res.string.listenbrainz_connect_token),
                    description = stringResource(Res.string.listenbrainz_description),
                ) { onOpenLogin(ScrobbleLoginProvider.LISTEN_BRAINZ) }
            } else {
                action(
                    id = "listenBrainzLogout",
                    title = stringResource(Res.string.listenbrainz_connected_as, listenBrainzAccount.account),
                    description = stringResource(Res.string.scrobble_tap_to_disconnect),
                    valueLabel = stringResource(Res.string.logout),
                    confirmationMessage = stringResource(Res.string.account_logout_confirm),
                ) { onDisconnectScrobble(ScrobbleProvider.LISTEN_BRAINZ) }
            }
        }
        group(
            "listenBrainzScrobbling",
            stringResource(Res.string.settings),
            enabled = settings.listenBrainzEnabled && listenBrainzAccount != null,
        ) {
            switch(
                id = "listenBrainzNowPlaying",
                title = stringResource(Res.string.scrobble_now_playing),
                description = stringResource(Res.string.listenbrainz_now_playing_description),
                checked = settings.listenBrainzUseNowPlaying,
                enabled = settings.listenBrainzEnabled && listenBrainzAccount != null,
            ) { settings.listenBrainzUseNowPlaying = it }
        }
    }

    host.deviceConnect?.let { builder.deviceConnectPage(it) }
    if (host.listenTogetherManager != null || host.onOpenListenTogether != null) {
        builder.customPage(
            SettingsPageId.LISTEN_TOGETHER,
            stringResource(Res.string.listen_together),
            settingsPageSubtitle(
                stringResource(Res.string.settings_listen_together_overview),
                integrationStatus(settings.listenTogetherEnabled, settings.listenTogetherUsername, requiresAccount = true),
            ),
            MetrolistIcons.Outlined.Headphones,
            SettingsTone.BLUE,
            searchTerms =
                listOf(
                    stringResource(Res.string.listen_together_description),
                    stringResource(Res.string.username),
                    stringResource(Res.string.listen_together_server),
                    stringResource(Res.string.listen_together_blocked_users),
                    stringResource(Res.string.listen_together_auto_approval_joins),
                    stringResource(Res.string.listen_together_auto_approval_suggestions),
                    stringResource(Res.string.listen_together_sync_volume),
                    stringResource(Res.string.server_logs),
                ),
        )
    }
    host.carLightsSettings?.let { carLightsGroups ->
        builder.page(
            SettingsPageId.CAR_LIGHTS,
            stringResource(Res.string.car_lights_title),
            stringResource(Res.string.settings_car_lights_overview),
            MetrolistIcons.Outlined.DirectionsCar,
            SettingsTone.ORANGE,
            searchTerms =
                listOf(
                    stringResource(Res.string.car_lights_enable),
                    stringResource(Res.string.car_lights_auto_connect),
                    stringResource(Res.string.car_lights_search),
                    stringResource(Res.string.car_lights_zone_central),
                    stringResource(Res.string.car_lights_zone_doors),
                    stringResource(Res.string.car_lights_zone_rear),
                    stringResource(Res.string.car_lights_vivid),
                ),
        ) {
            groups(carLightsGroups)
        }
    }
    builder.rootGroup(
        stringResource(Res.string.integrations),
        *listOfNotNull(
            SettingsPageId.LAST_FM,
            SettingsPageId.LISTEN_BRAINZ,
            SettingsPageId.DEVICE_CONNECT.takeIf { host.deviceConnect != null },
            SettingsPageId.LISTEN_TOGETHER.takeIf { host.listenTogetherManager != null || host.onOpenListenTogether != null },
            SettingsPageId.CAR_LIGHTS.takeIf { host.carLightsSettings != null },
        ).toTypedArray(),
    )
    return builder.build()
}

@Composable
internal fun integrationStatus(
    enabled: Boolean,
    account: String? = null,
    requiresAccount: Boolean = false,
): String =
    when {
        !enabled -> stringResource(Res.string.integration_off)
        !account.isNullOrBlank() -> stringResource(Res.string.integration_on_account, account)
        requiresAccount -> stringResource(Res.string.integration_on_signed_out)
        else -> stringResource(Res.string.integration_on)
    }

internal fun buildMobileDiscordPlaybackUpdate(
    playback: IntegrationPlaybackState?,
    settings: Settings,
    unknownArtist: String,
    unknownAlbum: String,
    button1Default: String,
    button2Default: String,
    now: Long = MetrolistClock.nowMs(),
): DiscordPlaybackUpdate =
    DiscordPlaybackUpdate(
        keepConnected = settings.enableDiscordIntegration,
        songId = playback?.song?.id,
        activity =
            if (settings.enableDiscordIntegration && playback != null) {
                buildDiscordActivity(playback, settings, unknownArtist, unknownAlbum, button1Default, button2Default, now)
            } else {
                null
            },
        isPlaying = playback?.isPlaying == true,
    )

internal fun buildDiscordActivity(
    playback: IntegrationPlaybackState,
    settings: Settings,
    unknownArtist: String = "",
    unknownAlbum: String = "",
    button1Default: String,
    button2Default: String,
    now: Long = MetrolistClock.nowMs(),
): DiscordActivity {
    val song = playback.song
    val artist = song.artists.joinToString { it.name }.ifBlank { unknownArtist }
    val duration = playback.durationMs.takeIf { it > 0 } ?: song.duration?.times(1000L).orEmptyDuration()
    val timestamps = discordPlaybackTimestamps(now, playback.positionMs, duration, playback.playbackSpeed, playback.isPlaying)
    return DiscordActivityBuilder.build(
        song = song,
        artistName = artist,
        albumName = song.album?.name,
        artistThumbnail =
            if (settings.discordRpcShowArtistIcon) {
                playback.artistArtworkUrl ?: song.artists.firstOrNull()?.thumbnail
            } else {
                null
            },
        songTitle = song.title,
        startTimestamp = timestamps.start,
        endTimestamp = timestamps.end,
        advancedMode = settings.discordAdvancedMode,
        activityType = settings.discordActivityType.toIntOrNull() ?: 2,
        activityName = settings.discordActivityName,
        stateTemplate = settings.discordStateTemplate,
        detailsTemplate = settings.discordDetailsTemplate,
        albumTemplate = settings.discordAlbumTemplate,
        btn1Enabled = settings.discordButton1Enabled,
        btn1Label = resolveDiscordButtonLabel(settings.discordButton1Text, DiscordDefaults.BUTTON1_LABEL, button1Default),
        btn1Url = settings.discordButton1Url,
        btn2Enabled = settings.discordButton2Enabled,
        btn2Label = resolveDiscordButtonLabel(settings.discordButton2Text, DiscordDefaults.BUTTON2_LABEL, button2Default),
        btn2Url = settings.discordButton2Url,
        basicBtn1Label = button1Default,
        basicBtn2Label = button2Default,
        unknownAlbum = unknownAlbum,
    )
}

private fun Long?.orEmptyDuration(): Long = this ?: 0

@Composable
private fun ScrobbleLoginDialog(
    provider: ScrobbleLoginProvider,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    onConnected: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val username = remember(provider) { TextFieldState() }
    val credentialState = remember(provider) { TextFieldState("") }
    val credential = credentialState.text.toString()
    val serverUrl = remember(provider) { TextFieldState(Settings.shared.listenBrainzApiUrl) }
    var connecting by remember(provider) { mutableStateOf(false) }
    var error by remember(provider) { mutableStateOf<String?>(null) }
    val isLastFm = provider == ScrobbleLoginProvider.LAST_FM
    val invalidLastFm = stringResource(Res.string.lastfm_invalid_credentials)
    val lastFmConnectionFailed = stringResource(Res.string.scrobble_connection_failed)
    val lastFmServiceError = stringResource(Res.string.lastfm_service_error)
    val invalidLastFmSession = stringResource(Res.string.lastfm_login_session_invalid)
    val listenBrainzFailed = stringResource(Res.string.listenbrainz_connect_failed)
    val invalidServerUrl = stringResource(Res.string.listenbrainz_invalid_server_url)

    AlertDialog(
        onDismissRequest = { if (!connecting) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (isLastFm) Res.string.lastfm_connect_title else Res.string.listenbrainz_connect_title,
                ),
            )
        },
        text = {
            Column(modifier = Modifier.width(IntrinsicSize.Min), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isLastFm) {
                    OutlinedTextField(
                        state = username,
                        modifier = Modifier.semantics { contentType = ContentType.Username },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        label = { Text(stringResource(Res.string.username)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = !connecting,
                    )
                }
                OutlinedSecureTextField(
                    state = credentialState,
                    modifier = Modifier.semantics { contentType = ContentType.Password },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    label = {
                        Text(
                            stringResource(
                                if (isLastFm) Res.string.password else Res.string.listenbrainz_user_token,
                            ),
                        )
                    },
                    enabled = !connecting,
                    textObfuscationMode = TextObfuscationMode.Hidden,
                )
                if (!isLastFm) {
                    OutlinedTextField(
                        state = serverUrl,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                        label = { Text(stringResource(Res.string.listenbrainz_server_url)) },
                        placeholder = { Text(ListenBrainz.DEFAULT_API_ROOT) },
                        supportingText = { Text(stringResource(Res.string.listenbrainz_server_url_description)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = !connecting,
                    )
                    TextButton(onClick = { onOpenUrl("https://listenbrainz.org/settings/") }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.listenbrainz_user_token))
                        Spacer(Modifier.width(8.dp))
                        Icon(MetrolistIcons.AutoMirrored.Filled.OpenInNew, stringResource(Res.string.open_website))
                    }
                }
                TextButton(
                    onClick = {
                        onOpenUrl(
                            if (isLastFm) {
                                "https://www.last.fm/join"
                            } else {
                                "https://listenbrainz.org/login/musicbrainz/?login_hint=register"
                            },
                        )
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.scrobble_create_account))
                    Spacer(Modifier.width(8.dp))
                    Icon(MetrolistIcons.AutoMirrored.Filled.OpenInNew, stringResource(Res.string.open_website))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !connecting && credential.isNotBlank() && (!isLastFm || username.text.isNotBlank()),
                onClick = {
                    connecting = true
                    error = null
                    scope.launch {
                        if (isLastFm) {
                            LastFM
                                .getMobileSession(GlobalYouTube.client, username.text.toString().trim(), credential)
                                .onSuccess { response ->
                                    val session = response.session
                                    if (session == null) {
                                        error = invalidLastFmSession
                                    } else {
                                        ScrobbleSessions.connectLastFm(session.name, session.key)
                                        onConnected()
                                    }
                                }.onFailure {
                                    error =
                                        when (it.lastFmLoginFailure()) {
                                            LastFmLoginFailure.INVALID_CREDENTIALS -> invalidLastFm
                                            LastFmLoginFailure.CONNECTION -> lastFmConnectionFailed
                                            LastFmLoginFailure.SERVICE -> lastFmServiceError
                                        }
                                }
                        } else {
                            val apiRoot = ListenBrainz.normalizeApiRoot(serverUrl.text.toString())
                            if (apiRoot == null) {
                                error = invalidServerUrl
                            } else {
                                ListenBrainz
                                    .validateToken(GlobalYouTube.client, credential.trim(), apiRoot)
                                    .onSuccess { user ->
                                        ScrobbleSessions.connectListenBrainz(user.username, credential.trim(), apiRoot)
                                        onConnected()
                                    }.onFailure {
                                        error = listenBrainzFailed
                                    }
                            }
                        }
                        connecting = false
                    }
                },
                shapes = ButtonDefaults.shapes(),
            ) {
                if (connecting) {
                    LoadingIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(Res.string.connect))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !connecting,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
