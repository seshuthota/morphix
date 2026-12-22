package com.morphix.runtime.engine

import com.morphix.core.api.Action
import com.morphix.core.api.Part
import com.morphix.core.api.Row
import com.morphix.runtime.definition.ActionSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Saved layouts name `item.id`. On a part row the start and the item id are filled in. */
class ActionResolverTest {

    private val part = Row.Video(
        id = "v1",
        url = "u",
        title = "Intro",
        itemId = "v1@0",
        part = Part(startMs = 0, endMs = 60_000, videoTitle = "Talk"),
    )

    private fun ref(path: String) = buildJsonObject { put("ref", path) }

    @Test
    fun `a part row opens at its start and removes by its item id`() {
        val open = ActionResolver.resolve(
            ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")) }),
            part,
        )
        assertEquals(Action.OpenVideo("v1", startMs = 0, endMs = 60_000), assertIs<Resolution.Resolved>(open).action)

        val remove = ActionResolver.resolve(
            ActionSpec(
                "collection.removeItem",
                buildJsonObject {
                    put("collectionId", "c1")
                    put("videoId", ref("item.id"))
                },
            ),
            part,
        )
        assertEquals(
            Action.CollectionRemoveItem("c1", "v1", itemId = "v1@0"),
            assertIs<Resolution.Resolved>(remove).action,
        )
        assertEquals("v1", (assertIs<Resolution.Resolved>(open).action as Action.OpenVideo).videoId)

        val tick = ActionResolver.resolve(
            ActionSpec(
                "part.markDone",
                buildJsonObject {
                    put("collectionId", "c1")
                    put("itemId", ref("item.id"))
                    put("done", true)
                },
            ),
            part,
        )
        assertEquals(
            Action.PartMarkDone("c1", "v1@0", done = true),
            assertIs<Resolution.Resolved>(tick).action,
        )

        val already = ActionResolver.resolve(
            ActionSpec(
                "part.markDone",
                buildJsonObject {
                    put("collectionId", "c1")
                    put("itemId", "v1@60000")
                    put("done", true)
                },
            ),
            part,
        )
        assertEquals(
            Action.PartMarkDone("c1", "v1@60000", done = true),
            assertIs<Resolution.Resolved>(already).action,
        )
    }

    @Test
    fun `a whole video does not gain a start or an item id`() {
        val row = Row.Video(id = "v1", url = "u", title = "Talk")
        val open = ActionResolver.resolve(
            ActionSpec("openVideo", buildJsonObject { put("videoId", ref("item.id")) }),
            row,
        )
        val opened = assertIs<Action.OpenVideo>(assertIs<Resolution.Resolved>(open).action)
        assertEquals("v1", opened.videoId)
        assertNull(opened.startMs)
        assertNull(opened.endMs)

        val remove = ActionResolver.resolve(
            ActionSpec(
                "collection.removeItem",
                buildJsonObject {
                    put("collectionId", "c1")
                    put("videoId", ref("item.id"))
                },
            ),
            row,
        )
        assertNull(assertIs<Action.CollectionRemoveItem>(assertIs<Resolution.Resolved>(remove).action).itemId)

        val tick = ActionResolver.resolve(
            ActionSpec(
                "part.markDone",
                buildJsonObject {
                    put("collectionId", "c1")
                    put("itemId", ref("item.id"))
                    put("done", true)
                },
            ),
            row,
        )
        assertEquals(
            Action.PartMarkDone("c1", "v1", done = true),
            assertIs<Resolution.Resolved>(tick).action,
        )
    }
}
