/*
 * WHAT: Считает разговоры и минуты за текущие «сутки Google», чтобы на главном экране было видно,
 * сколько бесплатного лимита Gemini уже потрачено.
 * HOW: Google не сообщает остаток лимита по ключу, поэтому приложение считает само. Дневной лимит
 * Gemini обнуляется в полночь по тихоокеанскому времени, так что «сутки» здесь — дата в Лос-Анджелесе.
 * Данные лежат в одном маленьком файле; при смене суток счётчик начинается заново.
 */
package com.flux.englishtutor.usage

import android.content.Context
import com.flux.englishtutor.lesson.replaceFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Расход за одни сутки Google: [sessions] разговоров, [seconds] секунд, [quotaHitAt] — когда Google отказал по лимиту. */
data class Usage(val day: String, val sessions: Int = 0, val seconds: Long = 0, val quotaHitAt: Long? = null)

class UsageStore(context: Context) {
    private val file = File(context.filesDir, "usage.json")

    suspend fun today(now: Long = System.currentTimeMillis()): Usage = lock.withLock { read(now) }

    suspend fun addSession(now: Long = System.currentTimeMillis()) = change(now) { it.copy(sessions = it.sessions + 1) }

    suspend fun addSeconds(seconds: Long, now: Long = System.currentTimeMillis()) =
        change(now) { it.copy(seconds = it.seconds + seconds.coerceAtLeast(0)) }

    suspend fun markQuotaHit(now: Long = System.currentTimeMillis()) = change(now) { it.copy(quotaHitAt = now) }

    private suspend fun change(now: Long, edit: (Usage) -> Usage) = lock.withLock {
        val updated = edit(read(now))
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(encode(updated))
            replaceFile(tmp, file)
        }
        Unit
    }

    private suspend fun read(now: Long): Usage = withContext(Dispatchers.IO) {
        val day = quotaDay(now)
        val saved = runCatching { decode(file.readText()) }.getOrNull()
        if (saved != null && saved.day == day) saved else Usage(day)
    }

    private companion object {
        /** Один на процесс: движок разговора и экран читают и пишут один файл. */
        val lock = Mutex()
    }
}

internal fun encode(usage: Usage): String = buildJsonObject {
    put("day", usage.day)
    put("sessions", usage.sessions)
    put("seconds", usage.seconds)
    usage.quotaHitAt?.let { put("quotaHitAt", it) }
}.toString()

internal fun decode(text: String): Usage? {
    val o = Json.parseToJsonElement(text).jsonObject
    return Usage(
        day = o["day"]?.jsonPrimitive?.contentOrNull ?: return null,
        sessions = o["sessions"]?.jsonPrimitive?.intOrNull ?: 0,
        seconds = o["seconds"]?.jsonPrimitive?.longOrNull ?: 0,
        quotaHitAt = o["quotaHitAt"]?.jsonPrimitive?.longOrNull,
    )
}

private val GOOGLE_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")
private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Дата «суток Google» для момента [now]. */
internal fun quotaDay(now: Long): String = Instant.ofEpochMilli(now).atZone(GOOGLE_ZONE).toLocalDate().toString()

/** Местное время ближайшего обнуления дневного лимита, например «11:00». */
internal fun resetClock(now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val next: ZonedDateTime = Instant.ofEpochMilli(now).atZone(GOOGLE_ZONE).toLocalDate().plusDays(1).atStartOfDay(GOOGLE_ZONE)
    return next.withZoneSameInstant(zone).format(CLOCK)
}

/** «1 разговор», «3 разговора», «12 разговоров». */
internal fun talks(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "разговоров"
        n % 10 == 1 -> "разговор"
        n % 10 in 2..4 -> "разговора"
        else -> "разговоров"
    }
    return "$n $word"
}

/** Строка для главного экрана. */
fun usageLine(usage: Usage, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
    val reset = resetClock(now, zone)
    val hit = usage.quotaHitAt
    if (hit != null) {
        val at = Instant.ofEpochMilli(hit).atZone(zone).format(CLOCK)
        return "Лимит Google на сегодня исчерпан (в $at). Обнулится в $reset. Потрачено: ${talks(usage.sessions)}, ${usage.seconds / 60} мин."
    }
    if (usage.sessions == 0) return "Сегодня разговоров ещё не было."
    return "Сегодня: ${talks(usage.sessions)}, ${usage.seconds / 60} мин."
}
