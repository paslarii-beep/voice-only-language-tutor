package com.flux.englishtutor.prompt

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptsTest {

    // Unit tests run with the module directory (app/) as working directory.
    private fun asset(path: String): String = File("src/main/assets/$path").readText()

    @Test
    fun fill_replacesEveryOccurrence() {
        assertEquals("1 and 1, 2", Prompts.fill("{{a}} and {{a}}, {{b}}", mapOf("a" to "1", "b" to "2")))
    }

    @Test
    fun fill_keepsUnknownPlaceholders() {
        assertEquals("{{x}} 1", Prompts.fill("{{x}} {{a}}", mapOf("a" to "1")))
    }

    @Test
    fun tutorBase_assembledInstructionHasLevelLanguageCorrectionsAndTopic() {
        val template = asset(Prompts.TUTOR_BASE)
        listOf(
            "{{level}}", "{{native_language}}", "{{topic_instruction}}", "{{recap}}",
            "{{persona}}", "{{profile}}", "{{review_items}}",
        ).forEach {
            assertTrue("missing $it", it in template)
        }
        val filled = Prompts.fill(
            template,
            mapOf(
                "level" to "B2", "native_language" to "Romanian", "topic_instruction" to "TOPIC-MARKER",
                "recap" to "RECAP-MARKER", "persona" to "PERSONA-MARKER", "profile" to "PROFILE-MARKER",
                "review_items" to "REVIEW-MARKER", "translation_rule" to "TRANSLATION-MARKER", "correction_rate" to "RATE-MARKER",
            ),
        )
        listOf(
            "PERSONA-MARKER", "PROFILE-MARKER", "REVIEW-MARKER", "TRANSLATION-MARKER", "RATE-MARKER", "set_corrections", "set_speed", "end_session", "change_topic", "set_persona",
            "closing summary", "square brackets", "cannot look at a screen", "check each such word once",
        ).forEach { assertTrue("missing $it", it in filled) }
        assertTrue("B2" in filled)
        assertTrue("Romanian" in filled)
        assertTrue("TOPIC-MARKER" in filled)
        listOf(
            "Tool 1, the quiet recast", "Tool 2, the spoken correction", "Can you say it?",
            "None of your own last three turns has a spoken correction in it",
            "They did not repeat and simply went on talking",
            "Welcome back:", "Warm-up:", "Only if this level is A1 or A2",
            "the learner's level is B2",
        ).forEach { assertTrue("missing $it", it in filled) }
        assertTrue("step out of the role briefly" in filled)
        assertTrue("Speak calmly and clearly" in filled)
        assertTrue("RECAP-MARKER" in filled)
        assertTrue("\"Start\"" in filled)
        assertTrue("\"Resume\"" in filled)
        assertFalse("{{" in filled)
    }

    @Test
    fun topicPreparation_hasAllPlaceholders() {
        val template = asset(Prompts.TOPIC_PREPARATION)
        listOf("{{level}}", "{{native_language}}", "{{topic}}").forEach {
            assertTrue("missing $it", it in template)
        }
        val filled = Prompts.fill(
            template,
            mapOf("level" to "B1", "native_language" to "Romanian", "topic" to "camping check-in"),
        )
        assertTrue("Focus points:" in filled)
        assertFalse("{{" in filled)
    }

    @Test
    fun lessonRecap_hasAllPlaceholders() {
        val template = asset(Prompts.LESSON_RECAP)
        listOf("{{level}}", "{{native_language}}", "{{topic_instruction}}", "{{recap}}", "{{transcript}}").forEach {
            assertTrue("missing $it", it in template)
        }
        val filled = Prompts.fill(
            template,
            mapOf(
                "level" to "B1", "native_language" to "Romanian", "topic_instruction" to "T", "recap" to "",
                "transcript" to "Learner: Hi\n",
            ),
        )
        assertFalse("{{" in filled)
    }

    @Test
    fun newLesson_hasPlaceholdersStartAndTool() {
        val template = asset(Prompts.NEW_LESSON)
        val placeholders = listOf("level", "native_language", "persona", "profile", "greeting", "continue_hint", "level_note", "lessons")
        placeholders.forEach { assertTrue("missing $it", "{{$it}}" in template) }
        val filled = Prompts.fill(template, placeholders.associateWith { "X-$it" } + mapOf("level" to "B1", "native_language" to "Romanian"))
        listOf("open_lesson", "review_mistakes", "end_session", "set_persona", "X-lessons", "X-greeting").forEach {
            assertTrue("missing $it", it in filled)
        }
        assertTrue("\"Start\"" in filled)
        assertTrue("create_lesson" in filled)
        assertTrue("Do not translate" in filled)
        assertTrue("Speak calmly and clearly" in filled)
        assertFalse("{{" in filled)
    }

    @Test
    fun levelCheck_hasPlaceholdersStartToolAndNoCorrections() {
        val template = asset(Prompts.LEVEL_CHECK)
        listOf("{{level}}", "{{native_language}}").forEach { assertTrue("missing $it", it in template) }
        val filled = Prompts.fill(template, mapOf("level" to "B1", "native_language" to "Romanian"))
        assertTrue("\"Start\"" in filled)
        assertTrue("finish_level_check" in filled)
        assertTrue("Never correct mistakes" in filled)
        assertFalse("{{" in filled)
    }

    @Test
    fun levelCheckEvaluation_hasPlaceholdersAndResultFields() {
        val template = asset(Prompts.LEVEL_CHECK_EVALUATION)
        listOf("{{level}}", "{{native_language}}", "{{transcript}}").forEach {
            assertTrue("missing $it", it in template)
        }
        val filled = Prompts.fill(
            template,
            mapOf("level" to "B1", "native_language" to "Romanian", "transcript" to "Learner: Hi\n"),
        )
        listOf("\"summary\"", "\"strengths\"", "\"weaknesses\"", "\"level\"", "\"focus_title\"", "\"focus_request\"")
            .forEach { assertTrue("missing field $it", it in filled) }
        assertTrue("Focus points:" in filled)
        assertFalse("{{" in filled)
    }

    @Test
    fun sessionReview_selectsOnlyCorrectionsWorthKeeping() {
        val template = asset(Prompts.SESSION_REVIEW)
        listOf("{{level}}", "{{source}}", "{{native_language}}").forEach { assertTrue("missing $it", it in template) }
        assertTrue("vocabulary" in template)
        assertTrue("worth keeping" in template)
        assertTrue("Skip trivial slips" in template)
        assertTrue("saved automatically" in template)
    }
}
