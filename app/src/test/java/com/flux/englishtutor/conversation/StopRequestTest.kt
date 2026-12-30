package com.flux.englishtutor.conversation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopRequestTest {
    @Test
    fun englishAndRussianRequests_areKnownWords() {
        assertTrue(askedToStop("ok that's enough for today", ""))
        assertTrue(askedToStop("хватит на сегодня", ""))
    }

    @Test
    fun anotherLanguage_isConfirmedByTheTutorsQuote() {
        // The app has no Spanish or Turkish word list: the tutor passes the learner's words.
        assertTrue(askedToStop("Basta por hoy, terminemos.", "Basta por hoy, terminemos"))
        assertTrue(askedToStop("bugünlük yeter bitirelim", "Bugünlük yeter, bitirelim."))
        // Speech recognition may miss a word: half of the quoted words are enough.
        assertTrue(askedToStop("basta por oi terminemos", "Basta por hoy, terminemos"))
    }

    @Test
    fun aQuoteTheLearnerNeverSaid_isNotARequest() {
        assertFalse(askedToStop("Can I have the bill, please?", ""))
        assertFalse(askedToStop("Can I have the bill, please?", "Terminemos por hoy"))
        assertFalse(askedToStop("", "let's finish"))
    }
}
