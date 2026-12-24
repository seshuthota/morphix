package com.morphix.runtime.definition

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class LayoutSwitchTest {
    private val base = defaultExperience()
    private val course = CollectionType("course", "Course", listOf(CollectionField("done", CollectionFieldType.Bool)))
    private val longerCourse = course.copy(fields = course.fields + CollectionField("note", CollectionFieldType.Text))
    private val recipe = CollectionType("recipe", "Recipe")

    @Test
    fun `types made since the layout was saved are kept, with today's fields`() {
        val merged = layoutOnto(base.copy(collectionTypes = listOf(longerCourse, recipe)), base.copy(collectionTypes = listOf(course)))
        assertEquals(listOf(longerCourse, recipe), merged.collectionTypes)
    }

    @Test
    fun `everything else comes from the saved layout`() {
        val saved = base.copy(contentRules = ContentRules(hideShorts = true))
        assertEquals(saved, layoutOnto(base, saved))
        assertEquals(base, layoutOnto(base, base))
    }
}
