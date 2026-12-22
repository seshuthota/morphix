package com.morphix.runtime.definition

import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class ModesTest {
    // 2026-12-21 is a Monday.
    private fun at(day: Int, time: String) = MomentContext(LocalDateTime.parse("2026-12-${day}T$time"))

    @Test
    fun `a night crosses midnight and belongs to the day it started`() {
        val night = Moment("23:00", "06:00")
        assertTrue(night.holds(at(21, "23:00")) && night.holds(at(22, "05:59")))
        assertFalse(night.holds(at(22, "06:00")) || night.holds(at(22, "22:59")))
        val monday = night.copy(days = listOf(Weekday.Mon))
        assertTrue(monday.holds(at(21, "23:30")) && monday.holds(at(22, "02:00")))
        assertFalse(monday.holds(at(21, "02:00")) || monday.holds(at(22, "23:30")))
    }

    @Test
    fun `days alone last the whole day, and an unknown state does not hold`() {
        val weekend = Moment(days = listOf(Weekday.Sat, Weekday.Sun))
        assertTrue(weekend.holds(at(26, "00:00")) && weekend.holds(at(27, "23:59")))
        assertFalse(weekend.holds(at(28, "00:00")))
        val mobile = Moment(network = NetworkKind.Mobile)
        assertFalse(mobile.holds(at(21, "12:00")))
        assertTrue(mobile.holds(at(21, "12:00").copy(network = NetworkKind.Mobile)))
    }

    private val stock = defaultExperience()
    private val sections = stock.screens.first { (it.root as? Node.Container)?.children.orEmpty().size > 1 }
        .root.let { it as Node.Container }.children.map { it.id }

    private fun apply(op: String, to: Experience = stock) =
        DefinitionPipeline.apply(to, assertIs<DecodeResult.Ok<Patch>>(PatchCodec.decode("""{"ops":[$op]}""")).value)

    private fun mode(fields: String, id: String = "m") = """{"op":"set_mode","mode":{"id":"$id","name":"M",$fields}}"""

    private fun applied(op: String, to: Experience = stock) = assertIs<PatchResult.Applied>(apply(op, to)).experience

    @Test
    fun `the later mode wins field by field, and nothing is written back`() {
        val first =
            applied(
                mode(""""when":{"from":"23:00","to":"06:00"},"theme":{"mode":"dark","pureBlack":true},"settings":{"autoplayNext":false}""")
            )
        val both = applied(mode(""""when":{"days":["mon"]},"theme":{"mode":"light"}""", id = "n"), first)
        val active = both.activeModes(at(21, "23:30"))
        assertEquals(stock.theme.copy(mode = ThemeMode.Light, pureBlack = true), both.themeIn(active))
        assertEquals(false, both.autoplayIn(active))
        assertEquals(stock.theme, both.theme)
        assertEquals(both.theme, both.themeIn(both.activeModes(at(22, "12:00"))))
        assertEquals(both, assertIs<DecodeResult.Ok<Experience>>(ExperienceCodec.decode(ExperienceCodec.encode(both))).value)
        assertEquals(first, applied("""{"op":"remove_mode","id":"n"}""", both))
    }

    @Test
    fun `show means only then, also while the mode is switched off`() {
        val (a, b) = sections
        val e = applied(mode(""""when":{"days":["mon"]},"show":["$a"],"hide":["$b"]"""))
        fun ids(e: Experience, day: Int) = e.withSections(e.activeModes(at(day, "12:00"))).allNodes().map { it.id }
        assertTrue(a in ids(e, 21) && b !in ids(e, 21))
        assertTrue(a !in ids(e, 22) && b in ids(e, 22))
        val off = e.copy(modes = e.modes.map { it.copy(enabled = false) })
        assertTrue(a !in ids(off, 21) && b in ids(off, 21))
        assertEquals(stock, stock.withSections(emptyList()))
    }

    @Test
    fun `modes that cannot work are refused`() {
        listOf(
            """"when":{},"theme":{"mode":"dark"}""",
            """"when":{"from":"23:00"},"theme":{"mode":"dark"}""",
            """"when":{"from":"11pm","to":"06:00"},"theme":{"mode":"dark"}""",
            """"when":{"from":"06:00","to":"06:00"},"theme":{"mode":"dark"}""",
            """"when":{"days":["mon"]}""",
            """"when":{"days":["mon"]},"theme":{"mode":"midnight"}""",
            """"when":{"days":["mon"]},"hide":["ghost"]""",
            """"when":{"days":["mon"]},"hide":[${sections.joinToString { "\"$it\"" }}]""",
            """"when":{"days":["mon"]},"show":[${sections.joinToString { "\"$it\"" }}]"""
        ).forEach { assertIs<PatchResult.Rejected>(apply(mode(it)), it) }
    }

    @Test
    fun `the next start is worked out from the hours and days`() {
        // A Monday.
        val noon = java.time.LocalDateTime.of(2026, 1, 5, 12, 0)
        assertEquals("next from Mon 23:00", ModeText.next(Moment(from = "23:00", to = "06:00"), noon))
        assertEquals("in its hours now", ModeText.next(Moment(from = "11:00", to = "13:00"), noon))
        assertEquals("next from Sat 00:00", ModeText.next(Moment(days = listOf(Weekday.Sat, Weekday.Sun)), noon))
        assertEquals("next from Mon 08:00", ModeText.next(Moment(from = "08:00", to = "09:00", days = listOf(Weekday.Mon)), noon))
        assertEquals(null, ModeText.next(Moment(network = NetworkKind.Mobile), noon))
    }
}
