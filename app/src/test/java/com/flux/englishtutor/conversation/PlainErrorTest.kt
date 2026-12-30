package com.flux.englishtutor.conversation

import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import org.junit.Assert.assertEquals
import org.junit.Test

class PlainErrorTest {
    @Test
    fun dnsFailure_isExplainedInPlainWords() {
        val text = plainError(
            "Could not prepare the lesson: Unable to resolve host \"generativelanguage.googleapis.com\": No address associated with hostname",
        )
        assertEquals(Texts.get(R.string.err_no_address), text)
    }

    @Test
    fun countryRefusal_andLostConnection_areExplained() {
        assertEquals(Texts.get(R.string.err_location), plainError("User location is not supported for the API use."))
        assertEquals(Texts.get(R.string.err_no_connection), plainError("Connection failed: timeout"))
        assertEquals(Texts.get(R.string.err_no_connection), plainError("failed to connect to generativelanguage.googleapis.com"))
    }

    @Test
    fun otherMessages_stayAsTheyAre() {
        assertEquals("Could not save the lesson.", plainError("Could not save the lesson."))
        // Отказ сервера (например, неверный ключ) — не «нет связи».
        assertEquals("Connection failed: HTTP 403", plainError("Connection failed: HTTP 403"))
    }
}
