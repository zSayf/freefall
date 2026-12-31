package io.github.colonelpanic8.freefall.skydive

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Base64
import io.github.colonelpanic8.freefall.auth.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.webrtc.VideoFrame
import java.io.ByteArrayOutputStream
import java.util.UUID

internal class CodexScreenPeer(
    context: Context,
    private val operator: CodexOperator,
    goal: String,
    onVoiceText: (String) -> Unit,
) : ScreenPeer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val voice = CodexVoice(context.applicationContext, onVoiceText)
    override val events = Channel<String>(64)

    @Volatile override var connected = true
        private set
    override val mediaStats: SkydiveMediaStats? get() = null
    val microphoneProblem get() = voice.problem
    private var task = goal
    private var memory = ""
    private var lastResult: JsonArray = JsonArray(emptyList())
    private var revision = 0L
    private var review: Job? = null
    private var active = goal.isNotBlank()
    private var awaitingReply = false
    private var steps = 0
    private var waiting = emptySet<String>()
    private var waitingRevision = 0L
    private var nextFrameAt = 0L

    suspend fun awaitMicrophone() = voice.awaitReady()

    override fun listen(enabled: Boolean) = voice.listen(enabled)

    override fun sampleMedia() = Unit

    override fun frame(frame: VideoFrame) = error("Codex accepts bitmap snapshots, not a WebRTC stream.")

    fun frame(
        bitmap: Bitmap,
        display: SkydiveDisplay,
    ) {
        val work =
            synchronized(lock) {
                if (!connected || !active || review != null || waiting.isNotEmpty() || SystemClock.uptimeMillis() < nextFrameAt) return
                val at = SystemClock.uptimeMillis()
                val epoch = revision
                val captured = MediaClock.process.anchor() + at
                val context =
                    buildJsonObject {
                        put("goal", task)
                        put("memory", memory)
                        put("last_result", lastResult)
                        put(
                            "screen",
                            buildJsonObject {
                                put("width", display.width)
                                put("height", display.height)
                            },
                        )
                    }
                val image =
                    ByteArrayOutputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it))
                        Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
                    }
                scope
                    .launch(start = CoroutineStart.LAZY) {
                        try {
                            check(steps < 200) { "Reached 200 actions. Submit a new request to continue." }
                            val action = operator.review(context, image)
                            val commands = action.commands(display)
                            synchronized(lock) {
                                if (!connected || revision != epoch) return@synchronized
                                memory = action.memory
                                active = !action.stops
                                awaitingReply = action.kind == "ask"
                                steps++
                                val updates =
                                    commands.map { command ->
                                        buildJsonObject {
                                            put("op", "ready")
                                            put("command_id", UUID.randomUUID().toString())
                                            put("input_video_capture_ntp_ms", captured)
                                            put("command", command)
                                        }
                                    }
                                waiting = updates.mapNotNull { it.str("command_id") }.toSet()
                                waitingRevision = epoch
                                emit(
                                    buildJsonObject {
                                        put("type", "computer.commands")
                                        put("updates", JsonArray(updates))
                                    },
                                )
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            synchronized(lock) {
                                if (revision == epoch && connected) {
                                    active = false
                                    val message =
                                        (error as? SkydiveFailure)?.message
                                            ?: "The ChatGPT request failed validation. No action was executed."
                                    emit(
                                        buildJsonObject {
                                            put("type", "computer.label.updated")
                                            put("text", message)
                                        },
                                    )
                                }
                            }
                        } finally {
                            synchronized(lock) { if (revision == epoch) review = null }
                        }
                    }.also { review = it }
            }
        work.start()
    }

    override fun send(text: String): Boolean =
        synchronized(lock) {
            if (!connected) return false
            val event = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return false
            when (event.str("type")) {
                "input.text.append" -> {
                    val update = event.str("text")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 16000 } ?: return false
                    revision++
                    review?.cancel()
                    review = null
                    task = if (awaitingReply) "$task\nUser answer: $update".takeLast(16000) else update
                    if (!awaitingReply) memory = ""
                    awaitingReply = false
                    active = true
                    steps = 0
                    nextFrameAt = 0
                    emit(
                        buildJsonObject {
                            put("type", "input.accepted")
                            put("client_event_id", event["event_id"] ?: JsonNull)
                        },
                    )
                }

                "computer.command.results" -> {
                    val results = event["results"] as? JsonArray ?: return false
                    val ours = results.mapNotNull { it as? JsonObject }.filter { it.str("command_id") in waiting }
                    waiting = waiting - ours.mapNotNull { it.str("command_id") }.toSet()
                    lastResult = JsonArray(ours)
                    nextFrameAt = SystemClock.uptimeMillis() + 250
                    if (waitingRevision == revision && ours.any { it.str("status") != "succeeded" }) {
                        active = false
                        emit(
                            buildJsonObject {
                                put("type", "computer.label.updated")
                                put("text", "An action was not completed. Check the screen and send a new request to continue.")
                            },
                        )
                    }
                }
            }
            true
        }

    private fun emit(event: JsonObject) {
        val identified = JsonObject(event + ("event_id" to kotlinx.serialization.json.JsonPrimitive(UUID.randomUUID().toString())))
        if (events.trySend(identified.toString()).isFailure) {
            connected = false
            events.close(SkydiveFailure("The local action queue is full. Start a new session."))
        }
    }

    override fun close() {
        synchronized(lock) {
            connected = false
            scope.cancel()
            voice.close()
            events.close()
        }
    }
}
