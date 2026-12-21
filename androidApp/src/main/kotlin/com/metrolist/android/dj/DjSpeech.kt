package com.metrolist.android.dj

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

internal sealed interface DjSpeech {
    data class Request(val text: String) : DjSpeech
    data object Unavailable : DjSpeech
    data object Unclear : DjSpeech
}

internal suspend fun listenForDjRequest(context: Context): DjSpeech {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
        return DjSpeech.Unavailable
    }
    val recognizer = try {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } catch (_: RuntimeException) {
        return DjSpeech.Unavailable
    }
    try {
        return withTimeoutOrNull(18_000) {
            suspendCancellableCoroutine { result ->
                fun complete(value: DjSpeech) {
                    if (result.isActive) result.resume(value)
                }
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit

                    override fun onError(error: Int) {
                        complete(when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> DjSpeech.Unclear
                            else -> DjSpeech.Unavailable
                        })
                    }

                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        complete(if (text.isBlank()) DjSpeech.Unclear else DjSpeech.Request(text))
                    }
                })
                val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE,
                        (context.resources.configuration.locales[0] ?: Locale.getDefault()).toLanguageTag(),
                    )
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                try {
                    recognizer.startListening(speech)
                } catch (_: RuntimeException) {
                    complete(DjSpeech.Unavailable)
                }
            }
        } ?: DjSpeech.Unclear
    } finally {
        recognizer.destroy()
    }
}
