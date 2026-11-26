package com.morphix.shell

import com.morphix.loadNotice
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionErrorCodes
import com.morphix.runtime.engine.LoadReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoadNoticeTest {
    private val broken = listOf(DefinitionError("decode_failed", "", "bad json", ""))
    private val tooNew = listOf(DefinitionError(DefinitionErrorCodes.SCHEMA_TOO_NEW, "", "schema 9", ""))
    private val time: (Long) -> String = { "day $it" }

    @Test
    fun `a normal load says nothing`() {
        assertNull(loadNotice(null, time))
        assertNull(loadNotice(LoadReport.Head("a"), time))
        assertNull(loadNotice(LoadReport.Seeded("a"), time))
        assertNull(loadNotice(LoadReport.Upgraded(4, "a", "b"), time))
    }

    @Test
    fun `a fallback names when the restored layout was saved`() {
        assertEquals(
            "Your latest layout couldn't be loaded. Restored the one from day 7.",
            loadNotice(LoadReport.FellBack("bad", "good", broken, restoredAt = 7), time),
        )
    }

    @Test
    fun `a layout from a newer app says so`() {
        assertEquals(
            "Your saved layout was saved by a newer version of Morphix. Started from the default; " +
                "your theme and speed are kept.",
            loadNotice(LoadReport.BuiltInDefault("bad", "d", tooNew), time),
        )
    }
}
