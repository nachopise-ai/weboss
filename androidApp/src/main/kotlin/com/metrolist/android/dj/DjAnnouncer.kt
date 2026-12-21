package com.metrolist.android.dj

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.dj_announce_artist
import com.metrolist.shared.generated.resources.dj_announce_track
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.jetbrains.compose.resources.getString
import java.util.Locale

internal class DjAnnouncer(
    context: Context,
    private val scope: CoroutineScope,
    private val duckMusic: (Boolean) -> Unit,
) {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var utteranceId = 0L

    init {
        engine = TextToSpeech(context) { status ->
            scope.launch {
                yield()
                val tts = engine ?: return@launch
                if (status != TextToSpeech.SUCCESS) return@launch
                val locale = Locale.getDefault()
                val voice = tts.voices.orEmpty()
                    .filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
                    .sortedByDescending { it.locale == locale }
                    .firstOrNull { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
                    ?: return@launch
                if (tts.setVoice(voice) != TextToSpeech.SUCCESS) return@launch
                tts.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = setDucking(id, true)
                    override fun onDone(id: String) = setDucking(id, false)
                    @Deprecated("Called by older speech engines")
                    override fun onError(id: String) = setDucking(id, false)
                    override fun onError(id: String, errorCode: Int) = setDucking(id, false)
                    override fun onStop(id: String, interrupted: Boolean) = setDucking(id, false)
                })
                ready = true
                pending?.let(::speak)
                pending = null
            }
        }
    }

    suspend fun announce(song: SongItem) {
        val artist = song.artists.firstOrNull()?.name?.takeIf(String::isNotBlank)
        val phrase = if (artist == null) {
            getString(Res.string.dj_announce_track, song.title.take(100))
        } else {
            getString(Res.string.dj_announce_artist, song.title.take(100), artist.take(70))
        }
        if (ready) speak(phrase) else pending = phrase
    }

    private fun speak(phrase: String) {
        duckMusic(false)
        engine?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, (++utteranceId).toString())
    }

    private fun setDucking(id: String, ducked: Boolean) {
        scope.launch {
            if (id == utteranceId.toString()) duckMusic(ducked)
        }
    }

    fun stop() {
        pending = null
        utteranceId++
        engine?.stop()
        duckMusic(false)
    }

    fun close() {
        stop()
        engine?.shutdown()
        engine = null
        ready = false
    }
}
