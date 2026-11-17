package com.morphix.assistant

import com.morphix.core.kernel.LabelInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelInterestLabelerTest {

    @Test
    fun `labels are read from the first JSON object and filtered`() {
        val text = "Sure!\n```json\n{\"a\": \"Rust Programming\", \"b\": \"Indian Cooking\", \"x\": \"Not asked\", \"c\": 3, \"d\": \"" +
            "x".repeat(60) + "\"}\n```"
        assertEquals(
            mapOf("a" to "Rust Programming", "b" to "Indian Cooking"),
            ModelInterestLabeler.parseLabels(text, setOf("a", "b", "c", "d")),
        )
        assertEquals(emptyMap<String, String>(), ModelInterestLabeler.parseLabels("no json here", setOf("a")))
    }

    @Test
    fun `the request carries titles, categories, tags and known names only`() {
        val body = ModelInterestLabeler.request(
            listOf(LabelInput("a", "Understanding Ownership in Rust", "Let's Get Rusty", "Science & Technology", listOf("rust"))),
            known = listOf("Baking"),
        )
        assertTrue(body.contains("\"known\":[\"Baking\"]"))
        assertTrue(body.contains("\"title\":\"Understanding Ownership in Rust\""))
        assertTrue(body.contains("\"tags\":[\"rust\"]"))
    }
}
