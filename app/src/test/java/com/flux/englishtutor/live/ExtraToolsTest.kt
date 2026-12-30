/*
 * Unit tests for the tutor's voice commands: their declaration in the setup and the parsing of calls.
 */
package com.flux.englishtutor.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtraToolsTest {

    private fun declarations(setup: String) =
        Json.parseToJsonElement(setup).jsonObject["setup"]!!.jsonObject["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray

    @Test
    fun setupMessage_declaresExtraToolsWithTheirParameters() {
        val tools = declarations(
            LiveProtocol.setupMessage(
                "m", "Aoede", "x", null,
                extraTools = listOf(LiveProtocol.CHANGE_TOPIC, LiveProtocol.OPEN_LESSON, LiveProtocol.END_SESSION),
            ),
        )
        assertEquals(listOf("change_topic", "open_lesson", "end_session"), tools.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        assertFalse("parameters" in tools[0].jsonObject)
        // The tutor passes the learner's own words, so a request to stop is recognised in any language.
        assertEquals("learner_words", tools[2].jsonObject["parameters"]!!.jsonObject["required"]!!.jsonArray[0].jsonPrimitive.content)
        val parameters = tools[1].jsonObject["parameters"]!!.jsonObject
        assertTrue("lesson_id" in parameters["properties"]!!.jsonObject)
        assertEquals("lesson_id", parameters["required"]!!.jsonArray[0].jsonPrimitive.content)
    }

    @Test
    fun setupMessage_keepsTheBaseToolsBesideExtraOnes() {
        val tools = declarations(
            LiveProtocol.setupMessage("m", "Aoede", "x", null, createLessonTool = true, extraTools = listOf(LiveProtocol.SET_PERSONA)),
        )
        assertEquals(listOf("create_lesson", "set_persona"), tools.map { it.jsonObject["name"]!!.jsonPrimitive.content })
    }

    @Test
    fun setupMessage_patientPauses_isOptional() {
        val plain = Json.parseToJsonElement(LiveProtocol.setupMessage("m", "Aoede", "x", null)).jsonObject["setup"]!!.jsonObject
        assertFalse("realtimeInputConfig" in plain)
        val patient = Json.parseToJsonElement(LiveProtocol.setupMessage("m", "Aoede", "x", null, patientPauses = true)).jsonObject["setup"]!!.jsonObject
        val detection = patient["realtimeInputConfig"]!!.jsonObject["automaticActivityDetection"]!!.jsonObject
        assertEquals("1500", detection["silenceDurationMs"]!!.jsonPrimitive.content)
    }

    @Test
    fun parse_readsExtraToolCallsWithArguments() {
        val events = LiveProtocol.parse(
            """{"toolCall":{"functionCalls":[{"id":"c1","name":"open_lesson","args":{"lesson_id":" med-lay-terms "}},{"id":"c2","name":"end_session"}]}}""",
        )
        assertEquals(
            listOf(
                ServerEvent.ToolCall("c1", "open_lesson", mapOf("lesson_id" to "med-lay-terms")),
                ServerEvent.ToolCall("c2", "end_session", emptyMap()),
            ),
            events,
        )
    }

    @Test
    fun parse_ignoresUnknownFunctions() {
        assertTrue(LiveProtocol.parse("""{"toolCall":{"functionCalls":[{"id":"c1","name":"format_disk"}]}}""").isEmpty())
    }

    @Test
    fun messages_haveTheLiveWireShape() {
        val text = Json.parseToJsonElement(LiveProtocol.textMessage("[Button: Next]")).jsonObject
        assertEquals("[Button: Next]", text["realtimeInput"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        val result = Json.parseToJsonElement(LiveProtocol.toolResultMessage("c1", "set_persona", "ok")).jsonObject
        val response = result["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("c1", response["id"]!!.jsonPrimitive.content)
        assertEquals("ok", response["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun setupMessage_languageHints_areOptional() {
        val plain = Json.parseToJsonElement(LiveProtocol.setupMessage("m", "Aoede", "x", null)).jsonObject["setup"]!!.jsonObject
        assertEquals("{}", plain["inputAudioTranscription"].toString())
        val hinted = Json.parseToJsonElement(
            LiveProtocol.setupMessage("m", "Aoede", "x", null, languageHints = listOf("en-US", "ru-RU")),
        ).jsonObject["setup"]!!.jsonObject
        assertEquals("""{"languageCodes":["en-US","ru-RU"]}""", hinted["inputAudioTranscription"].toString())
        assertEquals(
            "\"en-US\"",
            hinted["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject["languageCode"].toString(),
        )
        assertEquals("ru-RU", languageCodeOf("Russian"))
        assertEquals(null, languageCodeOf("Klingon"))
        // Not tied to Russian: other languages, a longer name, a name written in the language itself.
        assertEquals("es-ES", languageCodeOf(" spanish "))
        assertEquals("pt-BR", languageCodeOf("Brazilian Portuguese"))
        assertEquals("es-ES", languageCodeOf("Español"))
        assertEquals("ru-RU", languageCodeOf("русский"))
        assertEquals(null, languageCodeOf("English"))
    }
}
