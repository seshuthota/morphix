package com.morphix.runtime.definition

import com.morphix.runtime.definition.DefaultIds as Ids
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The hand-written Demo 1 patches against [defaultExperience]. They are data, not code paths: the
 * debug panel offers them as presets and `docs/experience-schema.md` prints them verbatim.
 */
object DemoPatches {
    /** Step 1 — hide Shorts from discovery sources (feed, search, channel videos, related). */
    val hideShorts = Patch(
        listOf(PatchOp.SetContentRules(buildJsonObject { put("hideShorts", true) })),
    )

    /** Step 2 — Home's feed becomes a compact list. */
    val compactList = Patch(
        listOf(PatchOp.SetProps(Ids.LATEST_LIST, buildJsonObject { put("cardStyle", "compact") })),
    )

    /** Step 3 — subscriptions (the Latest feed section) first. */
    val subscriptionsFirst = Patch(
        listOf(PatchOp.Move(Ids.LATEST_SECTION, Ids.HOME_ROOT, 0)),
    )

    /** Step 4 — a dark teal theme with large corners. */
    val theme = Patch(
        listOf(
            PatchOp.SetTheme(
                buildJsonObject {
                    put("mode", "dark")
                    put("dynamicColor", false)
                    put("seedColor", JsonPrimitive("#00897B"))
                    put("cornerRadius", "large")
                },
            ),
        ),
    )

    val all: List<Pair<String, Patch>> = listOf(
        "1. Hide Shorts" to hideShorts,
        "2. Compact list" to compactList,
        "3. Subscriptions first" to subscriptionsFirst,
        "4. Dark teal theme" to theme,
    )
}
