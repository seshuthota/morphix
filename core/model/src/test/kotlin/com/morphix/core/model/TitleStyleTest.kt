package com.morphix.core.model

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TitleStyleTest {
    @Test
    fun `titles that shout are told from acronyms and single loud words`() {
        listOf("THIS CHANGES EVERYTHING", "You WON'T BELIEVE what HAPPENED next", "ЭТО ПРОСТО ВЗРЫВ")
            .forEach { assertTrue(TitleStyle.isAllCaps(it), it) }
        listOf(
            "NASA and ESA on the ISS",
            "Rust in 100 seconds",
            "Why I LOVE this keyboard",
            "HTTP, JSON and REST: how web services work together today",
            "अब समझिए आसान भाषा में",
            ""
        ).forEach { assertFalse(TitleStyle.isAllCaps(it), it) }
    }
}
