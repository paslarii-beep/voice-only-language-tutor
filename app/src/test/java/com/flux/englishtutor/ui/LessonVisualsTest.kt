package com.flux.englishtutor.ui

import com.flux.englishtutor.lesson.LessonJson
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LessonVisualsTest {

    @Test
    fun catalogAsset_everyLessonHasKnownCategoryAndKnownIcon() {
        // Unit tests run with the module directory (app/) as working directory.
        val catalog = LessonJson.decodeCatalog(File("src/main/assets/lessons.json").readText())
        catalog.forEach {
            assertNotNull(it.id, it.category?.let { c -> CATEGORY_TINTS[c] })
            assertNotNull(it.id, it.icon?.let { k -> LESSON_ICONS[k] })
        }
        // Lessons of one kind (the ready-phrase drills, the medical role-plays) share an icon.
        assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        assertEquals(CATEGORY_TINTS.keys, catalog.map { it.category }.toSet())
    }
}
