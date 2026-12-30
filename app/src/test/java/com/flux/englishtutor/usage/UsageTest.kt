package com.flux.englishtutor.usage

import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import org.junit.Assert.assertEquals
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
    fun talks_takesThePluralFormFromResources() {
        // The word form itself ("разговор / разговора / разговоров") comes from res/values-xx.
        assertEquals(Texts.plural(R.plurals.usage_talks, 1), talks(1))
        assertEquals(Texts.plural(R.plurals.usage_talks, 21), talks(21))
    }

    @Test
    fun usageLine_showsCountMinutesAndReset() {
        val now = at("2026-12-28T21:00:00+03:00[Europe/Moscow]")
        assertEquals(
            Texts.get(R.string.usage_today, talks(3), 27),
            usageLine(Usage("2026-12-28", sessions = 3, seconds = 27 * 60 + 40), now, moscow),
        )
        assertEquals(Texts.get(R.string.usage_none), usageLine(Usage("2026-12-28"), now, moscow))
        val hit = usageLine(Usage("2026-12-28", 4, 600, quotaHitAt = at("2026-12-28T18:40:00+03:00[Europe/Moscow]")), now, moscow)
        // Both clock times are local: when the limit was hit and when it resets.
        assertEquals(Texts.get(R.string.usage_quota_hit, "18:40", "11:00", talks(4), 10), hit)
    }

    @Test
    fun encodeDecode_roundTrip() {
        val usage = Usage("2026-12-28", 2, 345, 1_798_000_000_000)
        assertEquals(usage, decode(encode(usage)))
        assertEquals(Usage("2026-12-28"), decode("""{"day":"2026-12-28"}"""))
    }
}
