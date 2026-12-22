package com.morphix.runtime.engine

import com.morphix.runtime.definition.Mode
import com.morphix.runtime.definition.ModeSettings
import com.morphix.runtime.definition.Moment
import com.morphix.runtime.definition.MomentContext
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.ThemeMode
import com.morphix.runtime.definition.defaultExperience
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeRuntimeTest {
    private val night = defaultExperience().copy(
        modes = listOf(
            Mode(
                "night",
                "Night",
                moment = Moment("23:00", "06:00"),
                theme = JsonObject(mapOf("mode" to JsonPrimitive("dark"))),
                settings = ModeSettings(autoplayNext = false)
            )
        )
    )

    @Test
    fun `the theme turns dark at the minute and back by itself`() = runTest {
        val start = LocalDateTime.parse("2026-12-21T22:58:40")
        val runtime = ModeRuntime(flowOf(night)) { MomentContext(start.plusNanos(currentTime * 1_000_000)) }
        val seen = mutableListOf<Pair<ThemeMode?, Long>>()
        val job = launch { runtime.theme.collect { seen += it?.mode to currentTime / 1_000 } }
        advanceTimeBy(8 * 60 * 60 * 1_000L)
        job.cancel()
        val expected: List<Pair<ThemeMode?, Long>> =
            listOf(ThemeMode.System to 0L, ThemeMode.Dark to 80L, ThemeMode.System to 80L + 7 * 3600)
        assertEquals(expected, seen.toList())
    }

    @Test
    fun `autoplay is overridden only while the mode holds`() {
        fun at(time: String) = ModeRuntime(flowOf(night)) { MomentContext(LocalDateTime.parse("2026-12-21T$time")) }
        assertEquals(false, at("23:30").autoplayNow(night))
        assertNull(at("12:00").autoplayNow(night))
    }

    @Test
    fun `sections change at the next refresh, not under the user`() = runTest {
        val screen = night.screens.first { (it.root as? Node.Container)?.children.orEmpty().size > 1 }
        val hidden = (screen.root as Node.Container).children.last().id
        val hiding = night.copy(modes = night.modes.map { it.copy(hide = listOf(hidden)) })
        var holds = false
        val controller =
            ScreenController(FakeCore(), flowOf(hiding), screen.id, backgroundScope, activeModes = { if (holds) it.modes else emptyList() })
        fun shown() = (controller.snapshot.value.screen?.root as? Node.Container)?.children.orEmpty().any { it.id == hidden }
        runCurrent()
        assertTrue(shown())
        holds = true
        runCurrent()
        assertTrue(shown())
        controller.refresh()
        runCurrent()
        assertFalse(shown())
    }
}
