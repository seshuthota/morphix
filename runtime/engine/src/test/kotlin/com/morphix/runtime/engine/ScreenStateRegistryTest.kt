package com.morphix.runtime.engine

import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.defaultExperience
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenStateRegistryTest {

    @Test
    fun `one controller per screen and params`() = runTest(UnconfinedTestDispatcher()) {
        val experience = MutableStateFlow<Experience?>(defaultExperience())
        val registry = ScreenStateRegistry(FakeCore(), experience, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val a = registry.acquire("collection", mapOf("collectionId" to "c1"))
        val b = registry.acquire("collection", mapOf("collectionId" to "c1"))
        val c = registry.acquire("collection", mapOf("collectionId" to "c2"))
        assertTrue(a === b)
        assertTrue(a !== c)
        assertEquals(2, registry.active.value.size)
        registry.releaseAll()
    }

    @Test
    fun `retain releases popped and removed screens`() = runTest(UnconfinedTestDispatcher()) {
        val experience = MutableStateFlow<Experience?>(defaultExperience())
        val registry = ScreenStateRegistry(FakeCore(), experience, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        val key = ScreenKey("collection", mapOf("collectionId" to "c1"))
        registry.acquire(key.screenId, key.params)
        registry.acquire("home")
        assertEquals(setOf(key, ScreenKey("home")), registry.active.value)

        registry.retain(setOf(key), experience.value)
        assertEquals(setOf(key), registry.active.value)

        val withoutCollection = defaultExperience().let { e ->
            e.copy(screens = e.screens.filterNot { it.id == "collection" })
        }
        registry.retain(setOf(key), withoutCollection)
        assertTrue(registry.active.value.isEmpty())
    }
}
