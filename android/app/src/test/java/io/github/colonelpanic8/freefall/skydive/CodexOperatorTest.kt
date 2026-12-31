package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.ChatGptTokens
import io.github.colonelpanic8.freefall.auth.SubscriptionAccess
import io.github.colonelpanic8.freefall.auth.str
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexOperatorTest {
    private val display = SkydiveDisplay(540, 1200, 1080, 2400)

    private fun action(kind: String): JsonObject =
        buildJsonObject {
            put("action", kind)
            put("x", 100)
            put("y", 100)
            put("x2", 200)
            put("y2", 200)
            put("text", "Hello")
            put("key", "home")
            put("tool", "pen")
            put("duration_ms", 250)
            put("memory", "")
            put(
                "points",
                JsonArray(
                    listOf(
                        JsonArray(listOf(JsonPrimitive(100), JsonPrimitive(100))),
                        JsonArray(listOf(JsonPrimitive(200), JsonPrimitive(200))),
                    ),
                ),
            )
        }

    private fun item(value: JsonObject) =
        "data: " +
            buildJsonObject {
                put("type", "response.output_item.done")
                put(
                    "item",
                    buildJsonObject {
                        put("type", "function_call")
                        put("name", "screen_action")
                        put("arguments", value.toString())
                    },
                )
            } + "\n\n"

    private val completed = "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"

    @Test
    fun `only one fully completed action may execute`() {
        assertEquals("tap", CodexOperator.decode(item(action("tap")) + completed).kind)
        assertTrue(runCatching { CodexOperator.decode(item(action("tap"))) }.isFailure)
        assertTrue(runCatching { CodexOperator.decode(item(action("tap")) + item(action("type")) + completed) }.isFailure)
        assertTrue(runCatching { CodexOperator.decode("data: {\"type\":\"response.failed\"}\n") }.isFailure)
    }

    @Test
    fun `all generated commands use the existing Android parser`() {
        for (kind in listOf("tap", "long_press", "swipe", "type", "key", "ink", "clear", "wait", "reply", "ask", "finish")) {
            val commands = CodexAction(action(kind)).commands(display)
            val parser = SkydiveCommands(display)
            commands.forEach { parser.parse(it) }
        }
    }

    @Test
    fun `invalid coordinates unsupported actions and local commands are rejected`() {
        for ((key, value) in listOf(
            "x" to JsonPrimitive(540),
            "action" to JsonPrimitive("shell"),
            "memory" to JsonPrimitive("x".repeat(1601)),
        )) {
            assertTrue(runCatching { CodexAction(JsonObject(action("tap") + (key to value))).commands(display) }.isFailure)
        }
        assertTrue(
            runCatching { CodexAction(JsonObject(action("type") + ("text" to JsonPrimitive("@ff apps")))).commands(display) }.isFailure,
        )
        assertTrue(runCatching { CodexAction(JsonObject(action("tap") + ("x" to JsonNull))).commands(display) }.isFailure)
    }

    @Test
    fun `consequential requests stop for human review`() {
        val action = CodexAction(action("confirm"))
        assertTrue(action.stops)
        assertEquals("computer.confirm", action.commands(display).single().str("type"))
        assertTrue(runCatching { SkydiveCommands(display).parse(action.commands(display).single()) }.isFailure)
    }

    @Test
    fun `model request uses selected model and only the screen tool`() {
        val operator = CodexOperator(SubscriptionAccess { error("No credentials in tests") }, "gpt-6-luna", "low", "")
        val payload = operator.payload(buildJsonObject { put("goal", "Describe the screen") }, "test-image")
        assertEquals("gpt-6-luna", payload.str("model"))
        assertEquals("required", payload.str("tool_choice"))
        assertFalse(payload.toString().contains("realtime/sd"))
        assertEquals("screen_action", (payload["tools"] as JsonArray).single().jsonObject.str("name"))
        assertEquals(payload, Json.parseToJsonElement(payload.toString()))
    }

    @Test
    fun `subscription requests use the fixed endpoint and keep server errors private`() =
        runBlocking {
            val access =
                SubscriptionAccess {
                    ChatGptTokens("", "test-token", "", "test-account", null, null, 0)
                }
            var status = 200
            val client =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        assertEquals("chatgpt.com", request.url.host)
                        assertEquals("/backend-api/codex/responses", request.url.encodedPath)
                        assertEquals("Bearer test-token", request.header("Authorization"))
                        Response
                            .Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(status)
                            .message("Test")
                            .body((if (status == 200) item(action("tap")) + completed else "private-server-details").toResponseBody())
                            .build()
                    }.build()
            val operator = CodexOperator(access, "gpt-6-luna", "low", "", client = client)
            assertEquals("tap", operator.review(buildJsonObject {}, "image").kind)
            status = 403
            val failure = runCatching { operator.review(buildJsonObject {}, "image") }.exceptionOrNull()
            assertTrue(failure is SkydiveFailure)
            assertFalse(failure?.message.orEmpty().contains("private-server-details"))
        }
}
