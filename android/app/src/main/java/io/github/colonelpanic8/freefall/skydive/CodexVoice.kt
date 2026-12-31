package io.github.colonelpanic8.freefall.skydive

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import java.io.Closeable

/** Android handles each utterance; recognition pauses while the reply is spoken. */
internal class CodexVoice(
    private val context: Context,
    private val onText: (String) -> Unit,
) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val ready = CompletableDeferred<Unit>()
    private var recognizer: SpeechRecognizer? = null
    private var wanted = false
    private var listening = false
    private var closed = false
    private var errors = 0

    @Volatile var problem: String? = null
        private set

    suspend fun awaitReady() = ready.await()

    fun listen(enabled: Boolean) {
        main.post {
            if (closed) return@post
            wanted = enabled
            if (enabled) {
                start()
            } else {
                listening = false
                recognizer?.cancel()
            }
        }
    }

    private fun start() {
        if (!wanted || closed || listening || problem != null) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("Allow microphone access in Android settings, or type a request.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            fail("Install or enable Android speech recognition, or type a request.")
            return
        }
        try {
            val speech =
                recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
                    recognizer = it
                    it.setRecognitionListener(
                        object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) {
                                errors = 0
                                ready.complete(Unit)
                            }

                            override fun onBeginningOfSpeech() = Unit

                            override fun onRmsChanged(rmsdB: Float) = Unit

                            override fun onBufferReceived(buffer: ByteArray?) = Unit

                            override fun onEndOfSpeech() = Unit

                            override fun onPartialResults(partialResults: Bundle?) = Unit

                            override fun onEvent(
                                eventType: Int,
                                params: Bundle?,
                            ) = Unit

                            override fun onResults(results: Bundle?) {
                                listening = false
                                if (!wanted || closed) return
                                results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    ?.trim()
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let(onText)
                                main.postDelayed({ start() }, 500)
                            }

                            override fun onError(error: Int) {
                                listening = false
                                if (!wanted || closed) return
                                if (error !in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                                    ++errors >= 3
                                ) {
                                    fail("Android speech recognition stopped. Mute and use Dictate or type a request.")
                                } else {
                                    main.postDelayed({ start() }, 1000)
                                }
                            }
                        },
                    )
                }
            listening = true
            speech.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false),
            )
        } catch (_: RuntimeException) {
            listening = false
            fail("Android speech recognition could not start. Use Dictate or type a request.")
        }
    }

    private fun fail(message: String) {
        problem = message
        ready.completeExceptionally(SkydiveFailure(message))
    }

    override fun close() {
        main.post {
            closed = true
            wanted = false
            main.removeCallbacksAndMessages(null)
            recognizer?.destroy()
            recognizer = null
        }
    }
}
