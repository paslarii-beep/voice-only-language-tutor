/*
 * WHAT: The learner's words and phrases collected from session reviews, brought back in later sessions.
 * HOW: One private JSON file. Each entry counts how often it was put into a session; the least
 * revisited come first, so every word returns a few times and then makes room for newer ones.
 * A damaged file is kept aside and never silently replaced.
 */
package com.flux.englishtutor.review

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

data class SavedWord(val english: String, val native: String, val added: Long, val shown: Int = 0)

class VocabStore internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "vocabulary.json"))

    /** Adds the words not saved yet (compared without case). */
    suspend fun add(items: List<VocabItem>) {
        if (items.isEmpty()) return
        lock.withLock {
            withContext(Dispatchers.IO) {
                val known = read()
                val keys = known.map { it.english.lowercase() }.toMutableSet()
                val now = System.currentTimeMillis()
                val fresh = items.filter { keys.add(it.english.lowercase()) }.map { SavedWord(it.english, it.native, now) }
                if (fresh.isNotEmpty()) write(known + fresh)
            }
        }
    }

    suspend fun all(): List<SavedWord> = lock.withLock { withContext(Dispatchers.IO) { read().sortedByDescending { it.added } } }

    /** Up to [count] words for a session: shown fewer than [MAX_SHOWN] times, least shown and newest first. */
    suspend fun takeForSession(count: Int): List<SavedWord> = lock.withLock {
        withContext(Dispatchers.IO) {
            val known = read()
            val chosen = known.filter { it.shown < MAX_SHOWN }
                .sortedWith(compareBy<SavedWord> { it.shown }.thenByDescending { it.added })
                .take(count)
            if (chosen.isNotEmpty()) {
                val keys = chosen.map { it.english }.toSet()
                write(known.map { if (it.english in keys) it.copy(shown = it.shown + 1) else it })
            }
            chosen
        }
    }

    suspend fun delete(english: String) = lock.withLock {
        withContext(Dispatchers.IO) { write(read().filterNot { it.english == english }) }
    }

    private fun read(): List<SavedWord> {
        if (!file.exists()) return emptyList()
        return try {
            Json.parseToJsonElement(file.readText()).jsonArray.map {
                val o = it.jsonObject
                SavedWord(
                    o.getValue("english").jsonPrimitive.content,
                    o.getValue("native").jsonPrimitive.content,
                    o.getValue("added").jsonPrimitive.long,
                    o["shown"]?.jsonPrimitive?.int ?: 0,
                )
            }
        } catch (e: IllegalArgumentException) {
            throw IOException("The vocabulary file is damaged.", e)
        } catch (e: NoSuchElementException) {
            throw IOException("The vocabulary file is incomplete.", e)
        }
    }

    private fun write(words: List<SavedWord>) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(
            buildJsonArray {
                words.forEach { word ->
                    addJsonObject {
                        put("english", word.english)
                        put("native", word.native)
                        put("added", word.added)
                        put("shown", word.shown)
                    }
                }
            }.toString(),
        )
        if (!com.flux.englishtutor.lesson.replaceFile(tmp, file)) throw IOException("Could not save the vocabulary.")
    }

    private companion object {
        const val MAX_SHOWN = 4
        val lock = Mutex()
    }
}
