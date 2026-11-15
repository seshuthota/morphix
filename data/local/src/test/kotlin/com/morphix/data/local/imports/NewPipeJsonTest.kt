package com.morphix.data.local.imports

import com.morphix.core.model.Subscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewPipeJsonTest {
    @Test
    fun `parses a valid export`() {
        val json = """
            {"subscriptions":[
              {"service_id":0,"url":"https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa","name":"Alpha"},
              {"service_id":0,"url":"https://www.youtube.com/@beta","name":"Beta"}
            ]}
        """.trimIndent()

        val outcome = NewPipeJson.parse(json)

        assertNull(outcome.fatalError)
        assertEquals(2, outcome.channels.size)
        assertEquals(0, outcome.skipped)
        assertEquals(0, outcome.failed)
        assertEquals("Alpha", outcome.channels[0].name)
        assertEquals("https://www.youtube.com/@beta", outcome.channels[1].url)
        assertNull(outcome.channels[1].channelId)
    }

    @Test
    fun `reports malformed json without throwing`() {
        val outcome = NewPipeJson.parse("""{"subscriptions":[""")

        assertNotNull(outcome.fatalError)
        assertEquals(0, outcome.channels.size)
        assertTrue(outcome.isFatal)
    }

    @Test
    fun `reports a non NewPipe document`() {
        assertNotNull(NewPipeJson.parse("""{"items":[]}""").fatalError)
        assertNotNull(NewPipeJson.parse("[]").fatalError)
        assertNotNull(NewPipeJson.parse("   ").fatalError)
    }

    @Test
    fun `skips other services and fails entries without a url`() {
        val json = """
            {"subscriptions":[
              {"service_id":0,"url":"https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa","name":"Alpha"},
              {"service_id":1,"url":"https://soundcloud.com/x","name":"Sound"},
              {"service_id":0,"name":"No URL"},
              {"service_id":0,"url":"https://www.youtube.com/@gamma"}
            ]}
        """.trimIndent()

        val outcome = NewPipeJson.parse(json)

        assertEquals(2, outcome.channels.size)
        assertEquals(1, outcome.skipped)
        assertEquals(1, outcome.failed)
        assertEquals(2, outcome.errors.size)
        // A missing name is tolerated; the planner derives one from the URL.
        assertNull(outcome.channels[1].name)
    }

    @Test
    fun `ignores unknown fields and non object entries`() {
        val json = """
            {"subscriptions":[
              {"service_id":0,"url":"https://www.youtube.com/@a","name":"A","extra":true},
              42
            ]}
        """.trimIndent()

        val outcome = NewPipeJson.parse(json)

        assertEquals(1, outcome.channels.size)
        assertEquals(1, outcome.failed)
        assertNull(outcome.fatalError)
    }

    @Test
    fun `export matches the NewPipe format`() {
        val exported = NewPipeJson.export(
            listOf(
                Subscription("UCb", "https://www.youtube.com/channel/UCb", "Beta"),
                Subscription("UCa", "https://www.youtube.com/channel/UCa", "Alpha"),
            ),
        )

        assertEquals(
            """{"subscriptions":[{"service_id":0,"url":"https://www.youtube.com/channel/UCa",""" +
                """"name":"Alpha"},{"service_id":0,"url":"https://www.youtube.com/channel/UCb",""" +
                """"name":"Beta"}]}""",
            exported,
        )
    }

    @Test
    fun `export round trips through the parser`() {
        val exported = NewPipeJson.export(
            listOf(Subscription("UCa", "https://www.youtube.com/channel/UCa", "Alpha")),
        )

        val outcome = NewPipeJson.parse(exported)

        assertEquals(1, outcome.channels.size)
        assertEquals("Alpha", outcome.channels.single().name)
    }
}
