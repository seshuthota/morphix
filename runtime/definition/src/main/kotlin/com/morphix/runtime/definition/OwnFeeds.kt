package com.morphix.runtime.definition

import com.morphix.core.api.Sources
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A feed the user had made (`add_feed`): one list over a `topic` source, either on a screen with a
 * tab of its own or in a section among the screen's inner tabs.
 */
data class OwnFeed(val title: String, val source: String, val screenId: String, val sectionId: String?)

/** What the buttons at the top of such a feed do. Its content is changed by the Assistant. */
object OwnFeeds {
    /** The feed that [screenId] shows (with [selectedTab] open), or null when it shows something else. */
    fun of(experience: Experience, screenId: String, selectedTab: String? = null): OwnFeed? {
        val screen = experience.screen(screenId) ?: return null
        val root = screen.root as? Node.Container ?: return null
        val section = if (root.kind == ContainerKind.Tabs) {
            root.children.firstOrNull { it.id == selectedTab } as? Node.Container ?: return null
        } else {
            null
        }
        val source = (section ?: root).components().singleOrNull()?.data ?: return null
        if (experience.dataSources[source]?.source != Sources.TOPIC) return null
        val tab = experience.navigation.tabs.firstOrNull { it.screen == screenId }
        return OwnFeed(section?.title ?: tab?.label ?: screen.title, source, screenId, section?.id)
    }

    /** Null when [name] is blank, too long for a tab or the name it has. */
    fun rename(experience: Experience, feed: OwnFeed, name: String): Patch? {
        val title = name.trim()
        if (title.isEmpty() || title.length > Limits.MAX_TAB_LABEL || title == feed.title) return null
        if (feed.sectionId != null) {
            return Patch(listOf(PatchOp.SetProps(feed.sectionId, buildJsonObject { put("title", title) })))
        }
        val index = experience.screens.indexOfFirst { it.id == feed.screenId }
        val screen = experience.screens.getOrNull(index) ?: return null
        return Patch(
            listOf(
                PatchOp.RemoveScreen(screen.id),
                PatchOp.AddScreen(screen.copy(title = title), index),
                tabs(experience.navigation.tabs.map { if (it.screen == screen.id) it.copy(label = title) else it }),
            ),
        ).takeIf { it.fits(experience) }
    }

    /** Takes the feed away with its tab and its data source. Null when the layout needs it, as when it is the start screen. */
    fun remove(experience: Experience, feed: OwnFeed): Patch? {
        val shown = if (feed.sectionId != null) {
            listOf(PatchOp.Remove(feed.sectionId))
        } else {
            listOf(tabs(experience.navigation.tabs.filterNot { it.screen == feed.screenId }), PatchOp.RemoveScreen(feed.screenId))
        }
        val all = Patch(shown + PatchOp.RemoveDataSource(feed.source))
        // Another list may show the same source; then only this one goes.
        return all.takeIf { it.fits(experience) } ?: Patch(shown).takeIf { it.fits(experience) }
    }

    private fun tabs(tabs: List<NavTab>) = PatchOp.SetNavigation(
        buildJsonObject {
            put(
                "tabs",
                DefinitionJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(NavTab.serializer()), tabs),
            )
        },
    )

    private fun Patch.fits(experience: Experience) = DefinitionPipeline.apply(experience, this) is PatchResult.Applied
}
