package com.morphix.runtime.definition

import com.morphix.core.api.RuleAmount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TuneFeedTest {

    private val source = DefaultIds.FOR_YOU_SOURCE

    private fun apply(base: Experience, op: String): PatchResult {
        val patch = assertIs<DecodeResult.Ok<Patch>>(PatchCodec.decode("{\"ops\":[$op]}")).value
        return DefinitionPipeline.apply(base, patch)
    }

    private fun tuned(base: Experience, fields: String) =
        assertIs<PatchResult.Applied>(apply(base, "{\"op\":\"tune_feed\",\"name\":\"$source\",$fields}")).experience

    private fun Experience.rules() = dataSources.getValue(source).rules

    @Test
    fun `rules are added, changed and removed by id and the rest of the source stays`() {
        val stock = defaultExperience()
        val news = "{\"id\":\"news\",\"match\":{\"about\":[\"news\"]},\"amount\":\"less\"}"
        val long = "{\"id\":\"long\",\"match\":{\"durationMinSec\":1200},\"amount\":\"more\"}"
        val two = tuned(tuned(stock, "\"rules\":[$news]"), "\"rules\":[$long]")
        assertEquals(listOf("news", "long"), two.rules().map { it.id })
        assertEquals(stock.dataSources.getValue(source), two.dataSources.getValue(source).copy(rules = emptyList()))

        val changed = tuned(two, "\"rules\":[${news.replace("less", "more")}],\"remove\":[\"long\"]")
        assertEquals(listOf("news" to RuleAmount.More), changed.rules().map { it.id to it.amount })
        assertEquals(changed.rules(), changed.query(source, emptyMap())!!.rules, "the runtime sees the rules")
    }

    @Test
    fun `a rule that cannot work is refused`() {
        val stock = defaultExperience()
        val wrong = listOf(
            "{\"id\":\"a\",\"match\":{\"about\":[\"x\"]}}",
            "{\"id\":\"a\",\"match\":{\"about\":[\"x\"]},\"amount\":\"less\",\"every\":6}",
            "{\"id\":\"a\",\"amount\":\"more\"}",
            "{\"id\":\"a\",\"match\":{\"about\":[\"x\"]},\"every\":1}",
            "{\"id\":\"a\",\"from\":{\"source\":\"history\"},\"every\":6}",
            "{\"id\":\"a\",\"from\":{\"source\":\"search\"},\"every\":6}"
        )
        wrong.forEach { rule ->
            val result = apply(stock, "{\"op\":\"tune_feed\",\"name\":\"$source\",\"rules\":[$rule]}")
            assertTrue(result is PatchResult.Rejected && result.errors.any { "rule" in it.message }, "$rule gave $result")
        }
    }

    @Test
    fun `only a For you source takes rules and only its own can be removed`() {
        val history = "{\"op\":\"tune_feed\",\"name\":\"nope\",\"remove\":[\"a\"]}"
        assertIs<PatchResult.Rejected>(apply(defaultExperience(), history))
        val unknown =
            assertIs<PatchResult.Rejected>(apply(defaultExperience(), "{\"op\":\"tune_feed\",\"name\":\"$source\",\"remove\":[\"a\"]}"))
        assertTrue("has no rule 'a'" in unknown.errors.single().message)
    }
}
