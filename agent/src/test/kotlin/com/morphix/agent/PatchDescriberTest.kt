package com.morphix.agent

import com.morphix.core.api.CapabilityCatalog
import com.morphix.runtime.definition.Node
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.allNodes
import com.morphix.runtime.definition.defaultExperience
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test

class PatchDescriberTest {

    private fun rules(json: String) = PatchDescriber.describe(PatchOp.SetContentRules(Json.parseToJsonElement(json).jsonObject))

    private fun page(json: String) = PatchDescriber.describe(PatchOp.SetVideoScreen(Json.parseToJsonElement(json).jsonObject))

    @Test
    fun `content rules are said in words`() {
        assertEquals("Blocked words: juggling, chess", rules("""{"blockedKeywords":["juggling","chess"]}"""))
        assertEquals("No blocked words", rules("""{"blockedKeywords":[]}"""))
        assertEquals("Shorts are hidden. Videos under 5 min are hidden", rules("""{"hideShorts":true,"minDurationSec":300}"""))
        assertEquals("Videos under 90 seconds are hidden", rules("""{"minDurationSec":90}"""))
        assertEquals("Blocked channels: 1", rules("""{"blockedChannels":["UC1"]}"""))
    }

    @Test
    fun `the video page is said in words`() {
        assertEquals(
            "Video page, top to bottom: player, info, related, comments",
            page("""{"sections":["player","info","related","comments"]}""")
        )
        assertEquals("Like counts are hidden", page("""{"showLikeCounts":false}"""))
        assertEquals("Videos play at 1.5x. Holding the video does nothing", page("""{"player":{"defaultSpeed":1.5,"holdSpeed":0}}"""))
    }

    @Test
    fun `a field without words, or taken back to its default, is still shown`() {
        assertEquals("something new: 3", rules("""{"somethingNew":3}"""))
        assertEquals("hide shorts: default", rules("""{"hideShorts":null}"""))
    }

    @Test
    fun `every event and action has words of its own`() {
        val catalog = CapabilityCatalog.Default
        assertEquals(emptySet(), catalog.events.map { it.name }.toSet() - PlainWords.EVENTS.keys)
        assertEquals(emptySet(), catalog.actions.map { it.name }.toSet() - PlainWords.ACTIONS.keys)
    }

    @Test
    fun `places are called by what the user sees, and lists go unsaid with their screen`() {
        val base = defaultExperience()
        val section = base.screens.first().root.allNodes().filterIsInstance<Node.Container>().first { it.title == "Continue watching" }
        val list = section.allNodes().filterIsInstance<Node.Component>().first { it.data != null }
        val onHome = "\"${section.title}\" on Home"
        fun said(vararg ops: PatchOp) = PatchDescriber.describe(Patch(ops.toList()), base = base)

        assertEquals(listOf("Remove $onHome"), said(PatchOp.Remove(section.id), PatchOp.RemoveDataSource(list.data!!)))
        assertEquals(
            listOf("Change $onHome: layout: grid, max items: 4"),
            said(PatchOp.SetProps(list.id, Json.parseToJsonElement("""{"layout":"grid","maxItems":4}""").jsonObject)),
        )
        val screen = base.screens.last()
        assertEquals(listOf("Remove the screen \"${screen.title}\""), said(PatchOp.RemoveScreen(screen.id)))
    }
}
