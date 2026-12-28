/*
 * Unit tests for the words a session review keeps: only ones the tutor really said in the session.
 */
package com.flux.englishtutor.review

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VocabularyReviewTest {

    private val source = ReviewSource(
        "lesson", "Doctor Visit",
        listOf(
            ReviewTurn("I need a... запись to the doctor", "In English that's: an appointment. Can you say the whole sentence?"),
            ReviewTurn("I need an appointment", "Great! By the way, a referral is the paper your doctor gives you."),
        ),
    )

    private fun parse(json: String) = ReviewProtocol.result(Json.parseToJsonElement(json).jsonObject, source)

    @Test
    fun keepsWordsTheTutorSaidAndDropsInventedOnes() {
        val result = parse(
            """{"summary":"s","objective":"o","corrections":[],"vocabulary":[
               {"english":"an appointment","native":"запись"},
               {"english":"Referral","native":"направление"},
               {"english":"stethoscope","native":"стетоскоп"},
               {"english":"","native":"пусто"}]}""",
        )
        assertEquals(listOf(VocabItem("an appointment", "запись"), VocabItem("Referral", "направление")), result.vocabulary)
    }

    @Test
    fun aReviewWithoutVocabularyIsStillValid() {
        assertTrue(parse("""{"summary":"s","objective":"o","corrections":[]}""").vocabulary.isEmpty())
    }

    @Test
    fun recordRoundTripKeepsVocabulary() {
        val result = parse("""{"summary":"s","objective":"o","corrections":[],"vocabulary":[{"english":"an appointment","native":"запись"}]}""")
        val record = SessionReview("review-1", 5L, source, result)
        assertEquals(record, ReviewJson.decode(ReviewJson.encode(record)))
    }

    @Test
    fun schemaAsksForVocabulary() {
        assertTrue("\"vocabulary\"" in ReviewProtocol.requestBody("p"))
    }
}
