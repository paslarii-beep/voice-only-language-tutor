/*
 * WHAT: Structured review requests and evidence-checked responses over the existing REST API.
 * HOW: Top-level feedback must be complete; invalid/unsupported correction items are discarded
 * individually so an honest review with zero accepted corrections remains a successful result.
 */
package com.flux.englishtutor.review

import com.flux.englishtutor.prompt.TopicProtocol
import kotlinx.serialization.json.*

object ReviewProtocol {
    fun requestBody(prompt: String): String = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", prompt) } }
            }
        }
        putJsonObject("generationConfig") {
            put("responseMimeType", "application/json")
            putJsonObject("responseSchema") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    putJsonObject("summary") { put("type", "STRING") }
                    putJsonObject("objective") { put("type", "STRING") }
                    putJsonObject("corrections") {
                        put("type", "ARRAY")
                        putJsonObject("items") {
                            put("type", "OBJECT")
                            putJsonObject("properties") {
                                for (field in listOf("original", "corrected")) {
                                    putJsonObject(field) { put("type", "STRING") }
                                }
                                for (field in listOf("learnerTurn", "tutorTurn")) {
                                    putJsonObject(field) { put("type", "INTEGER") }
                                }
                                putJsonObject("kind") {
                                    put("type", "STRING")
                                    putJsonArray("enum") { add("grammar"); add("vocabulary") }
                                }
                            }
                            putJsonArray("required") {
                                listOf("original", "corrected", "learnerTurn", "tutorTurn", "kind").forEach { add(it) }
                            }
                        }
                    }
                    putJsonObject("vocabulary") {
                        put("type", "ARRAY")
                        putJsonObject("items") {
                            put("type", "OBJECT")
                            putJsonObject("properties") {
                                putJsonObject("english") { put("type", "STRING") }
                                putJsonObject("native") { put("type", "STRING") }
                            }
                            putJsonArray("required") { add("english"); add("native") }
                        }
                    }
                }
                putJsonArray("required") { add("summary"); add("objective"); add("corrections") }
            }
        }
    }.toString()

    fun parseResponse(body: String, source: ReviewSource): ReviewResult? = try {
        val text = TopicProtocol.parseText(body)
        if (text == null) null else result(Json.parseToJsonElement(text).jsonObject, source)
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: NoSuchElementException) {
        null
    }

    internal fun result(value: JsonObject, source: ReviewSource): ReviewResult {
        val summary = value.requiredText("summary")
        val objective = value.requiredText("objective")
        val corrections = value.getValue("corrections").jsonArray.mapNotNull { element ->
            try {
                val item = element.jsonObject
                ReviewCorrection(
                    item.requiredText("original"), item.requiredText("corrected"),
                    item.getValue("learnerTurn").jsonPrimitive.int,
                    item.getValue("tutorTurn").jsonPrimitive.int,
                    item.requiredText("kind"),
                ).takeIf { it.supportedBy(source) }
            } catch (e: IllegalArgumentException) {
                null
            } catch (e: NoSuchElementException) {
                null
            }
        }
        // A word counts only when the tutor really said it in this session; older records have no list.
        val spoken = source.turns.joinToString(" ") { it.tutor }.lowercase()
        val vocabulary = (value["vocabulary"] as? JsonArray).orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val english = (item["english"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val native = (item["native"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (english.isEmpty() || native.isEmpty() || english.lowercase() !in spoken) null else VocabItem(english, native)
        }.distinctBy { it.english.lowercase() }
        return ReviewResult(summary, objective, corrections, vocabulary)
    }
}
