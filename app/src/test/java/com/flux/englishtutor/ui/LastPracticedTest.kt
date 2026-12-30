package com.flux.englishtutor.ui

import com.flux.englishtutor.R
import com.flux.englishtutor.i18n.Texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Unit tests have no Android resources: Texts returns the resource number with the arguments,
 * so each case checks which text was chosen and which number went into it.
 */
class LastPracticedTest {

    private val now = 10_000_000_000L
    private val hour = 3_600_000L

    @Test
    fun lastPracticed_describesElapsedTime() {
        val justNow = Texts.get(R.string.home_practiced_just_now)
        assertEquals(justNow, lastPracticed(now, now))
        assertEquals(justNow, lastPracticed(now - 59 * 60_000L, now))
        assertEquals(Texts.get(R.string.home_practiced_hours_ago, 1), lastPracticed(now - hour, now))
        assertEquals(Texts.get(R.string.home_practiced_hours_ago, 3), lastPracticed(now - 3 * hour, now))
        assertEquals(Texts.get(R.string.home_practiced_hours_ago, 23), lastPracticed(now - 23 * hour, now))
        val yesterday = Texts.get(R.string.home_practiced_yesterday)
        assertEquals(yesterday, lastPracticed(now - 24 * hour, now))
        assertEquals(yesterday, lastPracticed(now - 25 * hour, now))
        assertEquals(Texts.plural(R.plurals.home_practiced_days_ago, 2), lastPracticed(now - 49 * hour, now))
        assertEquals(Texts.plural(R.plurals.home_practiced_days_ago, 21), lastPracticed(now - 21 * 24 * hour, now))
    }

    @Test
    fun lastPracticed_usesADifferentTextForEachRange() {
        val texts = listOf(
            lastPracticed(now, now),
            lastPracticed(now - 3 * hour, now),
            lastPracticed(now - 25 * hour, now),
            lastPracticed(now - 49 * hour, now),
        )
        assertEquals(texts.size, texts.toSet().size)
        // The number is part of the text: 2 days and 3 days must not look the same.
        assertNotEquals(lastPracticed(now - 49 * hour, now), lastPracticed(now - 73 * hour, now))
        assertNotEquals(lastPracticed(now - 3 * hour, now), lastPracticed(now - 4 * hour, now))
    }
}
