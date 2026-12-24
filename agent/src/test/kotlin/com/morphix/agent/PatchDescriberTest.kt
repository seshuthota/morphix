package com.morphix.agent

import com.morphix.runtime.definition.PatchOp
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
        assertEquals("somethingNew = 3", rules("""{"somethingNew":3}"""))
        assertEquals("hideShorts = null", rules("""{"hideShorts":null}"""))
    }
}
