package com.morphix.data.local.imports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoutCsvTest {
    private val idAlpha = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val idBeta = "UCbbbbbbbbbbbbbbbbbbbbbb"

    @Test
    fun `handles bom quoted commas and escaped quotes`() {
        val csv = "\uFEFFChannel Id,Channel Url,Channel Title\r\n" +
            "$idAlpha,http://www.youtube.com/channel/$idAlpha,\"Alpha, Inc.\"\r\n" +
            "$idBeta,http://www.youtube.com/channel/$idBeta,\"Beta \"\"Two\"\"\"\r\n"

        val outcome = TakeoutCsv.parse(csv)

        assertNull(outcome.fatalError)
        assertEquals(2, outcome.channels.size)
        assertEquals("Alpha, Inc.", outcome.channels[0].name)
        assertEquals("Beta \"Two\"", outcome.channels[1].name)
        assertEquals(idAlpha, outcome.channels[0].channelId)
        assertEquals(0, outcome.failed)
    }

    @Test
    fun `accepts a case and space tolerant header in any order`() {
        val csv = " Channel  Title ,CHANNEL_URL, channel_id \n" +
            "Alpha,http://www.youtube.com/channel/$idAlpha,$idAlpha\n"

        val outcome = TakeoutCsv.parse(csv)

        assertNull(outcome.fatalError)
        assertEquals(1, outcome.channels.size)
        assertEquals("Alpha", outcome.channels[0].name)
    }

    @Test
    fun `rejects an unrecognized header`() {
        val outcome = TakeoutCsv.parse("Name,Link\nAlpha,https://example.com\n")

        assertNotNull(outcome.fatalError)
        assertTrue(outcome.channels.isEmpty())
    }

    @Test
    fun `skips blank lines and counts unusable rows`() {
        val csv = "Channel Id,Channel Url,Channel Title\n" +
            "\n" +
            ",,,\n" +
            "$idAlpha,http://www.youtube.com/channel/$idAlpha,Alpha\n" +
            ",,No id or url\n" +
            "not-a-channel-id,,Broken\n"

        val outcome = TakeoutCsv.parse(csv)

        assertEquals(1, outcome.channels.size)
        assertEquals(1, outcome.skipped)
        assertEquals(1, outcome.failed)
    }

    @Test
    fun `builds a channel url from the id when the url cell is empty`() {
        val csv = "Channel Id,Channel Url,Channel Title\n$idAlpha,,Alpha\n"

        val outcome = TakeoutCsv.parse(csv)

        assertEquals(1, outcome.channels.size)
        assertEquals("https://www.youtube.com/channel/$idAlpha", outcome.channels.single().url)
    }

    @Test
    fun `ignores trailing empty lines`() {
        val csv = "Channel Id,Channel Url,Channel Title\n" +
            "$idAlpha,http://www.youtube.com/channel/$idAlpha,Alpha\n\n\n"

        val outcome = TakeoutCsv.parse(csv)

        assertEquals(1, outcome.channels.size)
        assertEquals(0, outcome.failed)
    }

    @Test
    fun `csv reader keeps quoted newlines inside a field`() {
        val rows = TakeoutCsv.parseRows("a,\"line1\nline2\",c\n")

        assertEquals(1, rows.size)
        assertEquals(listOf("a", "line1\nline2", "c"), rows.single())
    }
}
