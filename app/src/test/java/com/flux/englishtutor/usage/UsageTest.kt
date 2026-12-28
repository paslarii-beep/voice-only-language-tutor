package com.flux.englishtutor.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class UsageTest {
    private val moscow = ZoneId.of("Europe/Moscow")
    private fun at(text: String): Long = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun quotaDay_followsPacificMidnight() {
        // 10:59 в Москве зимой — ещё вчерашние сутки Google, 11:01 — уже новые.
        assertEquals("2026-12-28", quotaDay(at("2026-12-29T10:59:00+03:00[Europe/Moscow]")))
        assertEquals("2026-12-29", quotaDay(at("2026-12-29T11:01:00+03:00[Europe/Moscow]")))
    }

    @Test
    fun resetClock_isElevenInMoscowInWinter_andTenInSummer() {
        assertEquals("11:00", resetClock(at("2026-12-28T21:00:00+03:00[Europe/Moscow]"), moscow))
        assertEquals("10:00", resetClock(at("2026-07-01T21:00:00+03:00[Europe/Moscow]"), moscow))
    }

    @Test
    fun talks_declinesRussianNoun() {
        assertEquals("1 разговор", talks(1))
        assertEquals("3 разговора", talks(3))
        assertEquals("5 разговоров", talks(5))
        assertEquals("11 разговоров", talks(11))
        assertEquals("21 разговор", talks(21))
    }

    @Test
    fun usageLine_showsCountMinutesAndReset() {
        val now = at("2026-12-28T21:00:00+03:00[Europe/Moscow]")
        assertEquals(
            "Сегодня: 3 разговора, 27 мин.",
            usageLine(Usage("2026-12-28", sessions = 3, seconds = 27 * 60 + 40), now, moscow),
        )
        assertTrue(usageLine(Usage("2026-12-28"), now, moscow).startsWith("Сегодня разговоров ещё не было"))
        val hit = usageLine(Usage("2026-12-28", 4, 600, quotaHitAt = at("2026-12-28T18:40:00+03:00[Europe/Moscow]")), now, moscow)
        assertTrue(hit, hit.startsWith("Лимит Google на сегодня исчерпан (в 18:40). Обнулится в 11:00."))
    }

    @Test
    fun encodeDecode_roundTrip() {
        val usage = Usage("2026-12-28", 2, 345, 1_798_000_000_000)
        assertEquals(usage, decode(encode(usage)))
        assertEquals(Usage("2026-12-28"), decode("""{"day":"2026-12-28"}"""))
    }
}
