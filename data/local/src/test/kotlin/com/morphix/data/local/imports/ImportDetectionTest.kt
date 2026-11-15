package com.morphix.data.local.imports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportDetectionTest {
    @Test
    fun `detects a NewPipe export from its content`() {
        val content = """{"subscriptions":[]}"""

        assertEquals(ImportFormat.NewPipeJson, ImportDetection.detect(content))
    }

    @Test
    fun `detects a takeout csv even when the name says json`() {
        val content = "\uFEFFChannel Id,Channel Url,Channel Title\n" +
            "UCaaaaaaaaaaaaaaaaaaaaaa,http://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa,Alpha\n"

        assertEquals(ImportFormat.TakeoutCsv, ImportDetection.detect(content))
    }

    @Test
    fun `returns null for unrelated content`() {
        assertNull(ImportDetection.detect("hello,world\n"))
        assertNull(ImportDetection.detect("   "))
    }
}
