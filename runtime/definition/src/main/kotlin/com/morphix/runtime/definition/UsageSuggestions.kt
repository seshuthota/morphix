package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import com.morphix.core.api.UsageLog
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A change the app offers from how it is used. Nothing is applied until the user confirms. */
data class Suggestion(val id: String, val title: String, val reason: String, val patch: Patch)

/**
 * Turns the on-device [UsageLog] into at most a few suggestions (plan P7, D9). Each one is a
 * validated patch; a rule whose patch the validator rejects is dropped, never forced.
 *
 * - **A section never opened:** shown on [MIN_SHOWN_DAYS] or more of the last [WINDOW_DAYS] days
 *   and never tapped → offer to remove it.
 * - **A repeated search:** the same text searched [MIN_SEARCHES] times on two or more days → offer a
 *   Home shelf with that search.
 *
 * A suggestion the user dismissed is not offered again for [SNOOZE_DAYS] days.
 */
object UsageSuggestions {
    const val WINDOW_DAYS = 14
    const val MIN_SHOWN_DAYS = 5
    const val MIN_SEARCHES = 3
    const val SNOOZE_DAYS = 30
    const val MAX_SUGGESTIONS = 3

    fun compute(experience: Experience, log: UsageLog, today: Long): List<Suggestion> {
        val since = today - WINDOW_DAYS + 1
        val candidates = unusedSections(experience, log, since) + repeatedSearches(experience, log, since)
        return candidates
            .filter { suggestion -> log.dismissed[suggestion.id]?.let { today - it >= SNOOZE_DAYS } ?: true }
            .filter { DefinitionPipeline.apply(experience, it.patch) is PatchResult.Applied }
            .take(MAX_SUGGESTIONS)
    }

    private fun unusedSections(experience: Experience, log: UsageLog, since: Long): List<Suggestion> =
        experience.screens.flatMap { screen ->
            val parents = mutableMapOf<String, Node.Container>()
            screen.root.walk { node, _, ancestors -> ancestors.lastOrNull()?.let { parents[node.id] = it } }
            screen.root.components()
                .filter { it.data != null && it.component in TAPPABLE }
                .mapNotNull { component ->
                    val shown = log.shownDays[component.id].orEmpty().count { it >= since }
                    val taps = log.clickDays[component.id].orEmpty().count { it >= since }
                    if (shown < MIN_SHOWN_DAYS || taps > 0) return@mapNotNull null
                    // Remove the whole section when this list is all it shows.
                    val parent = parents[component.id]
                    val target = parent?.takeIf {
                        it.kind == ContainerKind.Section &&
                            it.children.count { child -> child is Node.Component && child.data != null } == 1
                    } ?: component
                    val name = (target as? Node.Container)?.title?.takeIf { it.isNotBlank() } ?: component.id
                    Suggestion(
                        id = "remove:${target.id}",
                        title = "Remove \"$name\" from ${screen.title}",
                        reason = "Shown on $shown of the last $WINDOW_DAYS days, and you never opened anything in it.",
                        patch = Patch(listOf(PatchOp.Remove(target.id))),
                    )
                }
        }

    private fun repeatedSearches(experience: Experience, log: UsageLog, since: Long): List<Suggestion> {
        val home = experience.screen(DefaultIds.HOME) ?: return emptyList()
        val root = home.root as? Node.Container ?: return emptyList()
        val parent = if (root.kind == ContainerKind.Tabs) {
            root.children.firstOrNull { it.id == DefaultIds.HOME_TAB } as? Node.Container
                ?: root.children.firstOrNull() as? Node.Container
        } else {
            root
        } ?: return emptyList()
        val searched = experience.dataSources.values
            .filter { it.source == Sources.SEARCH }
            .mapNotNull { (it.params["text"] as? JsonPrimitive)?.content?.trim()?.lowercase() }
            .toSet()
        return log.searches.mapNotNull { (query, days) ->
            val recent = days.filter { it >= since }
            if (recent.size < MIN_SEARCHES || recent.toSet().size < 2 || query in searched) return@mapNotNull null
            val slug = slug(query) ?: return@mapNotNull null
            val source = "search_$slug"
            if (source in experience.dataSources || experience.findNode("${source}_section") != null) return@mapNotNull null
            val title = query.replaceFirstChar { it.uppercase() }.take(ComponentRegistry.MAX_SECTION_TITLE)
            val section = Node.Container(
                "${source}_section",
                ContainerKind.Section,
                title,
                null,
                listOf(
                    Node.Component(
                        "${source}_list",
                        ComponentNames.VIDEO_LIST,
                        buildJsonObject {
                            put("layout", "carousel")
                            put("maxItems", 10)
                        },
                        data = source,
                    ),
                ),
            )
            Suggestion(
                id = "search:$slug",
                title = "Add \"$title\" to Home",
                reason = "You searched \"$query\" ${recent.size} times in the last $WINDOW_DAYS days.",
                patch = Patch(
                    listOf(
                        PatchOp.SetDataSource(source, QuerySpec(Sources.SEARCH, mapOf("text" to JsonPrimitive(query)), limit = 10)),
                        PatchOp.Insert(parent.id, section, 0),
                    ),
                ),
            )
        }
    }

    private val TAPPABLE = setOf(ComponentNames.VIDEO_LIST, ComponentNames.CHANNEL_LIST, ComponentNames.COLLECTION_LIST)

    /** An id-safe form of a search, or null when nothing usable is left. */
    internal fun slug(query: String): String? =
        query.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24).trim('_').takeIf { it.isNotEmpty() }
}
