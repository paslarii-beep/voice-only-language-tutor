/*
 * Gemini Live API wire format (BidiGenerateContent over WebSocket, camelCase JSON).
 * Pure functions without Android dependencies, so they can be unit-tested on the JVM.
 */
package com.flux.englishtutor.live

import java.util.Locale
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Server events the session reacts to; all other server messages are ignored for now. */
sealed interface ServerEvent {
    data object SetupComplete : ServerEvent

    /** The user started speaking over the tutor: queued playback must be dropped. */
    data object Interrupted : ServerEvent

    /** Tutor audio: PCM 16-bit mono 24 kHz. */
    class Audio(val pcm: ByteArray) : ServerEvent

    /** The server finished generating the current turn (its audio may still be playing). */
    data object TurnComplete : ServerEvent

    /** A chunk of the transcription of the learner's speech; chunks are concatenated as they are. */
    data class InputTranscript(val text: String) : ServerEvent

    /** A chunk of the transcription of the tutor's speech; chunks are concatenated as they are. */
    data class OutputTranscript(val text: String) : ServerEvent

    /**
     * The tutor asks to create a lesson ([LiveProtocol.CREATE_LESSON]): [topic] and [details] are the
     * learner's request in their own words, untranslated; [callId] identifies the call in a reply.
     */
    data class CreateLesson(val callId: String, val topic: String, val details: String?) : ServerEvent

    /** The level-check tutor ended the interview ([LiveProtocol.FINISH_LEVEL_CHECK]). */
    data object FinishLevelCheck : ServerEvent

    /** Any other function call of the tutor (see [LiveProtocol.EXTRA_TOOLS]); [args] holds its string arguments. */
    data class ToolCall(val callId: String, val name: String, val args: Map<String, String>) : ServerEvent

    /** A handle that resumes the conversation on a new connection (sent only when resumable). */
    data class ResumptionHandle(val handle: String) : ServerEvent

    /** The server will soon terminate this connection. */
    data object GoAway : ServerEvent
}

/** Why the server ended a connection, as far as the session needs to know. */
enum class CloseCause {
    /** HTTP 429 / RESOURCE_EXHAUSTED: retrying cannot help. */
    QuotaExhausted,

    /** The server refused the session: a dead connection still holds it, or it expired. */
    ResumeRejected,

    Other,
}

object LiveProtocol {
    const val ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    /** The function the new-lesson session's tutor calls to create a lesson. */
    const val CREATE_LESSON = "create_lesson"

    /** The function the level-check session's tutor calls when the interview is over. */
    const val FINISH_LEVEL_CHECK = "finish_level_check"

    /** The learner asked to stop: the tutor has said its closing words. */
    const val END_SESSION = "end_session"

    /** The learner wants another lesson: the session goes back to choosing one. */
    const val CHANGE_TOPIC = "change_topic"

    /** Opens one of the lessons listed in the choosing session's instruction. */
    const val OPEN_LESSON = "open_lesson"

    const val START_LEVEL_CHECK = "start_level_check"
    const val REVIEW_MISTAKES = "review_mistakes"

    /** Changes the tutor's character; the reply carries the new character's description. */
    const val SET_PERSONA = "set_persona"

    /** Ученик просит ждать его дольше или отвечать быстрее. */
    const val SET_PAUSE = "set_pause"

    /** Ученик просит повторять реплики на родном языке или перестать. */
    const val SET_TRANSLATION = "set_translation"

    /** Ученик просит говорить медленнее или быстрее. */
    const val SET_SPEED = "set_speed"

    /** Ученик просит поправлять его чаще или реже. */
    const val SET_CORRECTIONS = "set_corrections"

    /** Tools beyond the base two: name to (description, parameter name to description; the first is required). */
    val EXTRA_TOOLS: Map<String, Pair<String, Map<String, String>>> = mapOf(
        END_SESSION to ("Ends the practice session. Call it only when the learner asked to stop or declined to practise, after you have said your closing words." to
            mapOf("learner_words" to "The learner's own words that asked to stop, copied exactly as they said them, in the language they used; do not translate them.")),
        CHANGE_TOPIC to ("Leaves the current lesson so that the learner can choose another lesson or topic. Call it when the learner asks to change the topic or lesson." to emptyMap()),
        OPEN_LESSON to ("Opens an existing lesson from the list in your instructions." to mapOf("lesson_id" to "The id of the lesson, exactly as listed.")),
        START_LEVEL_CHECK to ("Starts the spoken English level check." to emptyMap()),
        REVIEW_MISTAKES to ("Starts a short drill of the learner's saved mistakes." to emptyMap()),
        SET_PERSONA to ("Changes your character when the learner asks for a different tutor personality." to mapOf("persona" to "One of: friend, strict, playful, calm.")),
        SET_PAUSE to ("Changes how long you wait in silence before you answer. Call it when the learner asks for more time to think, asks you not to interrupt, or asks you to answer faster." to mapOf("change" to "One of: longer, shorter, or a number of seconds from 1 to 5.")),
        SET_TRANSLATION to ("Turns on or off repeating everything you say in the learner's native language. Call it when the learner asks you to translate what you say, or to stop translating." to mapOf("mode" to "One of: on, off.")),
        SET_SPEED to ("Changes how fast your voice is played. Call it when the learner asks you to speak slower or faster." to mapOf("change" to "One of: slower, faster.")),
        SET_CORRECTIONS to ("Changes how often you correct the learner aloud. Call it when the learner asks you to correct them more, to correct every mistake, or to correct them less." to mapOf("change" to "One of: more, less.")),
    )

    /**
     * WHAT: Setup for a new connection; with [resumptionHandle] it continues an earlier one.
     * HOW: Sliding-window compression removes the session length limit; resumption is always
     * enabled so the server keeps sending handles. Both speech directions are transcribed, for
     * the lesson transcript. With [createLessonTool], the tutor can call [CREATE_LESSON]; with
     * [finishLevelCheckTool], [FINISH_LEVEL_CHECK].
     */
    fun setupMessage(
        model: String,
        voice: String,
        systemInstruction: String,
        resumptionHandle: String?,
        createLessonTool: Boolean = false,
        finishLevelCheckTool: Boolean = false,
        extraTools: List<String> = emptyList(),
        patientPauses: Boolean = false,
        pauseMs: Int = 1500,
        noiseGuard: Boolean = false,
        languageHints: List<String> = emptyList(),
    ): String =
        buildJsonObject {
            putJsonObject("setup") {
                put("model", "models/$model")
                putJsonObject("generationConfig") {
                    putJsonArray("responseModalities") { add("AUDIO") }
                    putJsonObject("speechConfig") {
                        // Голос и произношение репетитора — всегда английские.
                        if (languageHints.isNotEmpty()) put("languageCode", languageHints.first())
                        putJsonObject("voiceConfig") {
                            putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                        }
                    }
                }
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { addJsonObject { put("text", systemInstruction) } }
                }
                if (createLessonTool || finishLevelCheckTool || extraTools.isNotEmpty()) {
                    putJsonArray("tools") {
                        addJsonObject {
                            putJsonArray("functionDeclarations") {
                                if (createLessonTool) {
                                    addJsonObject {
                                        put("name", CREATE_LESSON)
                                        put("description", "Creates a new practice lesson from the learner's request and opens it.")
                                        putJsonObject("parameters") {
                                            put("type", "OBJECT")
                                            putJsonObject("properties") {
                                                putJsonObject("topic") {
                                                    put("type", "STRING")
                                                    put("description", "The learner's request, in their own words and language, untranslated.")
                                                }
                                                putJsonObject("details") {
                                                    put("type", "STRING")
                                                    put("description", "Optional extra wishes of the learner, untranslated.")
                                                }
                                            }
                                            putJsonArray("required") { add("topic") }
                                        }
                                    }
                                }
                                if (finishLevelCheckTool) {
                                    addJsonObject {
                                        put("name", FINISH_LEVEL_CHECK)
                                        put("description", "Ends the level check after the interview, so the learner's answers are evaluated.")
                                    }
                                }
                                for (tool in extraTools) {
                                    val (description, parameters) = EXTRA_TOOLS.getValue(tool)
                                    addJsonObject {
                                        put("name", tool)
                                        put("description", description)
                                        if (parameters.isNotEmpty()) {
                                            putJsonObject("parameters") {
                                                put("type", "OBJECT")
                                                putJsonObject("properties") {
                                                    parameters.forEach { (name, text) ->
                                                        putJsonObject(name) {
                                                            put("type", "STRING")
                                                            put("description", text)
                                                        }
                                                    }
                                                }
                                                putJsonArray("required") { add(parameters.keys.first()) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (patientPauses || noiseGuard) {
                    putJsonObject("realtimeInputConfig") {
                        putJsonObject("automaticActivityDetection") {
                            if (patientPauses) {
                                // A language learner pauses to think: wait longer before taking the turn.
                                put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                                put("silenceDurationMs", pauseMs)
                            }
                            // Шум машины или комнаты не должен считаться началом реплики ученика.
                            if (noiseGuard) put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW")
                        }
                    }
                }
                putJsonObject("inputAudioTranscription") {
                    // Без подсказки сервер угадывает язык сам и слышит русский как испанский или итальянский.
                    if (languageHints.isNotEmpty()) putJsonArray("languageCodes") { languageHints.forEach { add(it) } }
                }
                putJsonObject("outputAudioTranscription") {}
                putJsonObject("contextWindowCompression") { putJsonObject("slidingWindow") {} }
                putJsonObject("sessionResumption") {
                    if (resumptionHandle != null) put("handle", resumptionHandle)
                }
            }
        }.toString()

    /** One microphone chunk: PCM 16-bit mono 16 kHz. */
    fun audioMessage(pcm: ByteArray): String =
        buildJsonObject {
            putJsonObject("realtimeInput") {
                putJsonObject("audio") {
                    put("data", Base64.getEncoder().encodeToString(pcm))
                    put("mimeType", "audio/pcm;rate=16000")
                }
            }
        }.toString()

    /** Tells the server the microphone stream paused, so it does not wait for more speech. */
    fun audioStreamEndMessage(): String =
        buildJsonObject { putJsonObject("realtimeInput") { put("audioStreamEnd", true) } }.toString()

    /**
     * Text that opens a fresh connection: "Resume" for a lesson with a recap (the tutor welcomes
     * the learner back), otherwise "Start" (the tutor begins the scenario), per the base template.
     */
    fun startMessage(resume: Boolean): String =
        buildJsonObject { putJsonObject("realtimeInput") { put("text", if (resume) "Resume" else "Start") } }.toString()

    /** A control message from the app, for example a steering-wheel button; the base template explains the brackets. */
    fun textMessage(text: String): String =
        buildJsonObject { putJsonObject("realtimeInput") { put("text", text) } }.toString()

    /** Answers a tool call with a short [result], so that the tutor can go on. */
    fun toolResultMessage(callId: String, name: String, result: String): String =
        buildJsonObject {
            putJsonObject("toolResponse") {
                putJsonArray("functionResponses") {
                    addJsonObject {
                        put("id", callId)
                        put("name", name)
                        putJsonObject("response") { put("result", result) }
                    }
                }
            }
        }.toString()

    /** Answers a [CREATE_LESSON] call that failed, so the tutor tells the learner and asks again. */
    fun createLessonErrorMessage(callId: String, error: String): String =
        buildJsonObject {
            putJsonObject("toolResponse") {
                putJsonArray("functionResponses") {
                    addJsonObject {
                        put("id", callId)
                        put("name", CREATE_LESSON)
                        putJsonObject("response") { put("error", error) }
                    }
                }
            }
        }.toString()

    fun closeCause(reason: String): CloseCause = when {
        "RESOURCE_EXHAUSTED" in reason || reason.contains("quota", ignoreCase = true) -> CloseCause.QuotaExhausted
        reason.contains("already connected", ignoreCase = true) ||
            reason.contains("not found", ignoreCase = true) ||
            reason.contains("expired", ignoreCase = true) -> CloseCause.ResumeRejected
        else -> CloseCause.Other
    }

    fun parse(text: String): List<ServerEvent> {
        val root = Json.parseToJsonElement(text).jsonObject
        val events = mutableListOf<ServerEvent>()
        if ("setupComplete" in root) events += ServerEvent.SetupComplete
        root["serverContent"]?.jsonObject?.let { content ->
            if (content["interrupted"]?.jsonPrimitive?.booleanOrNull == true) events += ServerEvent.Interrupted
            content["modelTurn"]?.jsonObject?.get("parts")?.jsonArray?.forEach { part ->
                val data = part.jsonObject["inlineData"]?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
                if (data != null) events += ServerEvent.Audio(Base64.getDecoder().decode(data))
            }
            val input = content["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            if (!input.isNullOrEmpty()) events += ServerEvent.InputTranscript(input)
            val output = content["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            if (!output.isNullOrEmpty()) events += ServerEvent.OutputTranscript(output)
            if (content["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) events += ServerEvent.TurnComplete
        }
        root["sessionResumptionUpdate"]?.jsonObject?.let { update ->
            val handle = update["newHandle"]?.jsonPrimitive?.contentOrNull
            val resumable = update["resumable"]?.jsonPrimitive?.booleanOrNull == true
            if (resumable && !handle.isNullOrEmpty()) events += ServerEvent.ResumptionHandle(handle)
        }
        root["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray?.forEach { element ->
            val call = element as? JsonObject ?: return@forEach
            val name = (call["name"] as? JsonPrimitive)?.contentOrNull
            if (name == FINISH_LEVEL_CHECK) {
                events += ServerEvent.FinishLevelCheck
                return@forEach
            }
            if (name != null && name in EXTRA_TOOLS) {
                val callId = (call["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val values = (call["args"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
                    (value as? JsonPrimitive)?.contentOrNull?.trim()?.let { key to it }
                }.toMap()
                events += ServerEvent.ToolCall(callId, name, values)
                return@forEach
            }
            if (name != CREATE_LESSON) return@forEach
            val id = (call["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val args = call["args"] as? JsonObject
            val topic = (args?.get("topic") as? JsonPrimitive)?.contentOrNull?.trim()
            if (topic.isNullOrEmpty()) return@forEach
            val details = (args?.get("details") as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
            events += ServerEvent.CreateLesson(id, topic, details)
        }
        if ("goAway" in root) events += ServerEvent.GoAway
        return events
    }
}

/**
 * Код языка (BCP-47) по названию родного языка из настроек; null, если название незнакомо.
 * Название пишут по-английски ("Spanish"), но понимается и уточнение ("Brazilian Portuguese"),
 * и название на самом языке ("español", "русский"). Английский кода не получает: он и так первый.
 */
internal fun languageCodeOf(name: String): String? {
    val typed = name.trim().lowercase()
    if (typed.isEmpty()) return null
    NATIVE_CODES[typed]?.let { return it }
    typed.split(NOT_A_LETTER).forEach { word -> NATIVE_CODES[word]?.let { return it } }
    return NATIVE_CODES.values.firstOrNull { code ->
        val locale = Locale.forLanguageTag(code)
        locale.getDisplayLanguage(locale).lowercase() == typed
    }
}

private val NOT_A_LETTER = Regex("[^\\p{L}]+")

/** Английское название языка — код для распознавания речи. */
private val NATIVE_CODES = mapOf(
    "russian" to "ru-RU", "ukrainian" to "uk-UA", "belarusian" to "be-BY", "romanian" to "ro-RO",
    "german" to "de-DE", "french" to "fr-FR", "spanish" to "es-ES", "portuguese" to "pt-BR",
    "italian" to "it-IT", "polish" to "pl-PL", "turkish" to "tr-TR", "dutch" to "nl-NL",
    "czech" to "cs-CZ", "slovak" to "sk-SK", "hungarian" to "hu-HU", "bulgarian" to "bg-BG",
    "serbian" to "sr-RS", "croatian" to "hr-HR", "greek" to "el-GR", "swedish" to "sv-SE",
    "norwegian" to "nb-NO", "danish" to "da-DK", "finnish" to "fi-FI", "lithuanian" to "lt-LT",
    "latvian" to "lv-LV", "estonian" to "et-EE", "kazakh" to "kk-KZ", "uzbek" to "uz-UZ",
    "azerbaijani" to "az-AZ", "georgian" to "ka-GE", "armenian" to "hy-AM", "hebrew" to "he-IL",
    "arabic" to "ar-EG", "persian" to "fa-IR", "hindi" to "hi-IN", "bengali" to "bn-BD",
    "urdu" to "ur-PK", "tamil" to "ta-IN", "telugu" to "te-IN", "marathi" to "mr-IN",
    "indonesian" to "id-ID", "malay" to "ms-MY", "filipino" to "fil-PH", "vietnamese" to "vi-VN",
    "thai" to "th-TH", "chinese" to "zh-CN", "japanese" to "ja-JP", "korean" to "ko-KR",
)
