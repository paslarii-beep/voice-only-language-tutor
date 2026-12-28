package com.flux.englishtutor.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainErrorTest {
    @Test
    fun dnsFailure_isExplainedInPlainWords() {
        val text = plainError(
            "Could not prepare the lesson: Unable to resolve host \"generativelanguage.googleapis.com\": No address associated with hostname",
        )
        assertTrue(text, text.startsWith("Телефон не нашёл адрес Google"))
    }

    @Test
    fun countryRefusal_andLostConnection_areExplained() {
        assertTrue(plainError("User location is not supported for the API use.").startsWith("Gemini недоступен"))
        assertTrue(plainError("Connection failed: timeout").startsWith("Нет связи с Google"))
        assertTrue(plainError("failed to connect to generativelanguage.googleapis.com").startsWith("Нет связи с Google"))
    }

    @Test
    fun otherMessages_stayAsTheyAre() {
        assertEquals("Could not save the lesson.", plainError("Could not save the lesson."))
        // Отказ сервера (например, неверный ключ) — не «нет связи».
        assertEquals("Connection failed: HTTP 403", plainError("Connection failed: HTTP 403"))
    }
}
