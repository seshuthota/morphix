package com.morphix.usage

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileUsageStoreTest {
    private val dir: File = Files.createTempDirectory("usage").toFile()
    private val file = File(dir, FileUsageStore.FILE_NAME)
    private var day = 20_000L

    private fun TestScope.store(enabled: MutableStateFlow<Boolean>) =
        FileUsageStore(file, enabled, CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))) { day }

    @Test
    fun `nothing is recorded while off, and turning it off deletes the log`() = runTest {
        val enabled = MutableStateFlow(false)
        val store = store(enabled)
        store.searched("Rust")
        store.sectionsShown(listOf("a"))
        assertEquals(0, store.log.value.searches.size)
        assertFalse(file.exists())

        enabled.value = true
        store.searched("  Rust ")
        store.sectionsShown(listOf("a"))
        store.sectionsShown(listOf("a"))
        store.itemClicked("a")
        advanceTimeBy(3_000)
        assertEquals(mapOf("rust" to listOf(day)), store.log.value.searches)
        assertEquals("one entry per day", listOf(day), store.log.value.shownDays["a"])
        assertTrue(file.exists())

        enabled.value = false
        assertFalse(file.exists())
        assertTrue(store.log.value.shownDays.isEmpty())
    }

    @Test
    fun `the log survives a restart and old days are dropped`() = runTest {
        val enabled = MutableStateFlow(true)
        val first = store(enabled)
        first.sectionsShown(listOf("old"))
        day += 10
        first.sectionsShown(listOf("new"))
        first.dismiss("remove:x")
        advanceTimeBy(3_000)

        day += FileUsageStore.KEEP_DAYS - 5
        val second = store(enabled)
        assertEquals(setOf("new"), second.log.value.shownDays.keys)
        assertEquals(setOf("remove:x"), second.log.value.dismissed.keys)
    }
}
