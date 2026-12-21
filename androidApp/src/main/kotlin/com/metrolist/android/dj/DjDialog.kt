package com.metrolist.android.dj

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.genai.common.FeatureStatus
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.dj_ai_download_failed
import com.metrolist.shared.generated.resources.dj_ai_queue
import com.metrolist.shared.generated.resources.dj_ask
import com.metrolist.shared.generated.resources.dj_chill
import com.metrolist.shared.generated.resources.dj_cloud_checking
import com.metrolist.shared.generated.resources.dj_cloud_clipboard
import com.metrolist.shared.generated.resources.dj_cloud_connected
import com.metrolist.shared.generated.resources.dj_cloud_connection_failed
import com.metrolist.shared.generated.resources.dj_cloud_disconnect
import com.metrolist.shared.generated.resources.dj_cloud_invalid
import com.metrolist.shared.generated.resources.dj_cloud_local_fallback
import com.metrolist.shared.generated.resources.dj_cloud_login
import com.metrolist.shared.generated.resources.dj_cloud_missing_key
import com.metrolist.shared.generated.resources.dj_cloud_open_failed
import com.metrolist.shared.generated.resources.dj_cloud_queue
import com.metrolist.shared.generated.resources.dj_cloud_studio
import com.metrolist.shared.generated.resources.dj_downloading
import com.metrolist.shared.generated.resources.dj_enable_gemini
import com.metrolist.shared.generated.resources.dj_get
import com.metrolist.shared.generated.resources.dj_history_unmatched
import com.metrolist.shared.generated.resources.dj_listening
import com.metrolist.shared.generated.resources.dj_local_playback_only
import com.metrolist.shared.generated.resources.dj_mood
import com.metrolist.shared.generated.resources.dj_no_songs
import com.metrolist.shared.generated.resources.dj_party
import com.metrolist.shared.generated.resources.dj_preparing
import com.metrolist.shared.generated.resources.dj_request_example
import com.metrolist.shared.generated.resources.dj_request_unmatched
import com.metrolist.shared.generated.resources.dj_screen_title
import com.metrolist.shared.generated.resources.dj_send
import com.metrolist.shared.generated.resources.dj_speech_empty
import com.metrolist.shared.generated.resources.dj_speech_permission
import com.metrolist.shared.generated.resources.dj_speech_unavailable
import com.metrolist.shared.generated.resources.dj_start_mix
import com.metrolist.shared.generated.resources.dj_stop
import com.metrolist.shared.generated.resources.dj_tap_to_speak
import com.metrolist.shared.generated.resources.dj_taste
import com.metrolist.shared.generated.resources.dj_title
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.weboss_mark
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource as sharedPainterResource
import org.jetbrains.compose.resources.stringResource

private val djPanel = Color(0xFF141517)
private val djBorder = Color(0xFF46474A)
private val djBlue = Color(0xFF182B3D)
private val djBlueBorder = Color(0xFF5A9FD4)
private val geminiKeysUrl = "https://aistudio.google.com/apikey".toUri()

@Composable
internal fun DjDialog(database: MusicDatabase, player: PlayerConnection, account: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val focus = LocalFocusManager.current
    val planner = remember(database) { DjPlanner(database) }
    val scope = rememberCoroutineScope()
    var mood by remember { mutableStateOf(DjMood.Personal) }
    var request by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var speechJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<StringResource?>(null) }
    var modelStatus by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var apiKey by remember(account) {
        mutableStateOf(account?.let { DjGemini.readKey(personalDjKeys().optString(it)) })
    }
    var connecting by remember { mutableStateOf(false) }
    var visitedStudio by rememberSaveable(account) { mutableStateOf(false) }
    var connectionError by remember { mutableStateOf<StringResource?>(null) }
    val title = stringResource(Res.string.dj_title)
    val aiTitle = stringResource(Res.string.dj_ai_queue)
    val cloudTitle = stringResource(Res.string.dj_cloud_queue)
    val sendLabel = stringResource(Res.string.dj_send)

    fun openAiStudio() {
        if (context.startActivitySafely(Intent(Intent.ACTION_VIEW, geminiKeysUrl))) {
            visitedStudio = true
            connectionError = null
        } else {
            connectionError = Res.string.dj_cloud_open_failed
        }
    }

    fun connectPersonalDj() {
        if (account == null || connecting) return
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = clipboard?.primaryClip?.takeIf { it.itemCount == 1 }
        val keyText = DjGemini.readKey(clip?.getItemAt(0)?.text)
        if (keyText == null) {
            connectionError = Res.string.dj_cloud_missing_key
            return
        }
        connectionError = null
        connecting = true
        scope.launch {
            try {
                when (DjGemini.validate(keyText)) {
                    DjGemini.Validation.Available -> {
                        Settings.shared.djGeminiApiKeys = personalDjKeys().put(account, keyText).toString()
                        apiKey = keyText
                    }
                    DjGemini.Validation.Rejected -> connectionError = Res.string.dj_cloud_invalid
                    DjGemini.Validation.Unavailable -> connectionError = Res.string.dj_cloud_connection_failed
                }
            } finally {
                connecting = false
            }
        }
    }

    fun startMix(phrase: String? = null) {
        if (apiKey == null || progress != null || listening || connecting) return
        focus.clearFocus()
        progress = Res.string.dj_preparing
        error = null
        scope.launch {
            try {
                val mix = if (phrase == null) {
                    planner.prepare(mood, player.currentSong.value)
                } else {
                    planner.prepareRequest(phrase, apiKey) { progress = Res.string.dj_cloud_local_fallback }
                }
                val mixTitle = when (mix.model) {
                    DjModel.Local -> title
                    DjModel.Nano -> aiTitle
                    DjModel.Cloud -> cloudTitle
                }
                if (mix.songs.isEmpty()) {
                    error = when {
                        mix.historyOnly -> Res.string.dj_history_unmatched
                        phrase == null -> Res.string.dj_no_songs
                        else -> Res.string.dj_request_unmatched
                    }
                } else if (player.startDj(mix.songs, mixTitle)) {
                    onDismiss()
                } else {
                    error = Res.string.dj_local_playback_only
                }
            } catch (_: TimeoutCancellationException) {
                error = Res.string.error_unknown
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = Res.string.error_unknown
            } finally {
                progress = null
            }
        }
    }

    fun listen() {
        if (apiKey == null || listening || progress != null || connecting) return
        focus.clearFocus()
        error = null
        listening = true
        speechJob = scope.launch {
            val result = try {
                listenForDjRequest(context)
            } finally {
                listening = false
            }
            when (result) {
                is DjSpeech.Request -> {
                    request = result.text.take(240)
                    startMix(request)
                }
                DjSpeech.Unavailable -> error = Res.string.dj_speech_unavailable
                DjSpeech.Unclear -> error = Res.string.dj_speech_empty
            }
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else error = Res.string.dj_speech_permission
    }
    fun onOrbClick() {
        if (apiKey == null) {
            if (account == null || connecting) return
            if (visitedStudio) connectPersonalDj() else openAiStudio()
        } else if (listening) {
            speechJob?.cancel()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listen()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speechJob?.cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            speechJob?.cancel()
        }
    }
    val connected = apiKey != null
    LaunchedEffect(planner, connected) {
        modelStatus = if (connected) planner.modelStatus() else null
    }
    val controlsEnabled = connected && progress == null && !listening && !connecting
    val orbStatus = when {
        connecting -> Res.string.dj_cloud_checking
        !connected && visitedStudio -> Res.string.dj_cloud_clipboard
        !connected -> Res.string.dj_get
        listening -> Res.string.dj_listening
        else -> Res.string.dj_tap_to_speak
    }
    val orbLabel = stringResource(if (listening) Res.string.cancel else orbStatus)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.back), tint = Color.White)
                }
                Image(sharedPainterResource(Res.drawable.weboss_mark), null, Modifier.size(32.dp))
                Text("WeBoss", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp),
            ) {
                Text(stringResource(Res.string.dj_screen_title), color = Color.White, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                if (connected) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(Res.string.dj_cloud_connected), Modifier.weight(1f), color = djBlueBorder)
                        TextButton(enabled = controlsEnabled, onClick = {
                            Settings.shared.djGeminiApiKeys = personalDjKeys().apply { remove(account) }.toString()
                            apiKey = null
                            visitedStudio = false
                        }) { Text(stringResource(Res.string.dj_cloud_disconnect), color = Color.White) }
                    }
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(
                        enabled = progress == null && !connecting && (connected || account != null),
                        onClickLabel = orbLabel, role = Role.Button, onClick = ::onOrbClick,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 270.dp), contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.weboss_dj_orbit), null, Modifier.size(270.dp))
                        Image(sharedPainterResource(Res.drawable.weboss_mark), null, Modifier.size(74.dp))
                    }
                    Text(stringResource(orbStatus),
                        color = if (listening) djBlueBorder else Color.White, style = MaterialTheme.typography.titleMedium)
                }

                if (!connected) {
                    Text(stringResource(if (account == null) Res.string.dj_cloud_login else Res.string.dj_cloud_studio), color = Color.LightGray)
                    connectionError?.let { Text(stringResource(it), color = Color(0xFFFFB9B2)) }
                    if (visitedStudio && account != null) {
                        TextButton(onClick = ::openAiStudio, enabled = !connecting) {
                            Text("Google AI Studio", color = Color.White)
                        }
                    }
                }

                Text(stringResource(Res.string.dj_mood), color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    DjMood.entries.forEach { option ->
                        val selected = mood == option
                        val shape = RoundedCornerShape(12.dp)
                        Surface(
                            modifier = Modifier.weight(1f).clip(shape)
                                .selectable(selected = selected, enabled = controlsEnabled, role = Role.RadioButton) { mood = option },
                            color = if (selected) djBlue else djPanel,
                            shape = shape,
                            border = BorderStroke(1.dp, if (selected) djBlueBorder else djBorder),
                        ) {
                            Box(Modifier.heightIn(min = 50.dp).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                                Text(stringResource(when (option) {
                                    DjMood.Personal -> Res.string.dj_taste
                                    DjMood.Chill -> Res.string.dj_chill
                                    DjMood.Party -> Res.string.dj_party
                                }), color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { startMix() },
                    enabled = controlsEnabled,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color.LightGray),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                ) {
                    Box(Modifier.size(31.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(MetrolistIcons.Filled.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(20.dp))
                    }
                    Text(stringResource(Res.string.dj_start_mix),
                        modifier = Modifier.padding(start = 12.dp), color = Color.White, fontWeight = FontWeight.Bold)
                }

                Text(stringResource(Res.string.dj_ask), color = Color.White, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = request,
                    onValueChange = { request = it.take(240) },
                    enabled = controlsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(Res.string.dj_request_example), color = Color.LightGray) },
                    shape = RoundedCornerShape(15.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedContainerColor = djPanel, unfocusedContainerColor = djPanel,
                        focusedBorderColor = Color.White, unfocusedBorderColor = djBorder,
                        cursorColor = Color.White,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (request.isNotBlank()) startMix(request) }),
                    maxLines = 2,
                    trailingIcon = {
                        val canSend = controlsEnabled && request.isNotBlank()
                        IconButton(onClick = { startMix(request) }, enabled = canSend,
                            modifier = Modifier.semantics { contentDescription = sendLabel }) {
                            Box(Modifier.size(32.dp).background(if (canSend) Color.White else djBorder, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Text("↑", color = if (canSend) Color.Black else Color.White, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    },
                )
                progress?.let {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = djBlueBorder)
                    Text(stringResource(it), color = Color.White)
                }
                error?.let { Text(stringResource(it), color = Color(0xFFFFB9B2)) }
                if (modelStatus == FeatureStatus.DOWNLOADABLE || modelStatus == FeatureStatus.DOWNLOADING) {
                    TextButton(enabled = controlsEnabled, onClick = {
                        progress = Res.string.dj_downloading
                        error = null
                        scope.launch {
                            try {
                                if (!planner.downloadModel()) error = Res.string.dj_ai_download_failed
                                modelStatus = planner.modelStatus()
                            } finally { progress = null }
                        }
                    }) { Text(stringResource(Res.string.dj_enable_gemini), color = Color.White) }
                }
                if (player.hasActiveDj()) {
                    TextButton(enabled = progress == null && !listening && !connecting, onClick = { player.endDj(); onDismiss() }) {
                        Text(stringResource(Res.string.dj_stop), color = Color.White)
                    }
                }
            }
        }
    }
}

private fun personalDjKeys(): JSONObject =
    try {
        JSONObject(Settings.shared.djGeminiApiKeys)
    } catch (_: JSONException) {
        JSONObject()
    }
