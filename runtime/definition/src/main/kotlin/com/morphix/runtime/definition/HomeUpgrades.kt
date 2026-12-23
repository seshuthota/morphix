package com.morphix.runtime.definition

/**
 * Brings a saved Home layout up to the current built-in one without a reset, so the user's other
 * changes (tabs, theme, screens) stay. Each upgrade inspects the layout and returns the patch it
 * needs, or null when there is nothing to do.
 */
object HomeUpgrades {
    private const val OLD_LATEST_SECTION = "latest_section"
    private const val OLD_TRENDING_SECTION = "trending_section"

    /**
     * For you becomes Home's endless main feed with its "Not interested" / "Don't recommend
     * channel" menu: the old Latest and Trending sections leave Home (the subscriptions feed stays on
     * its own screen), and the For you section is replaced by the built-in one in the same place, or
     * after Continue watching when there was none.
     */
    fun forYouMainFeed(experience: Experience): Patch? {
        val home = experience.screen(DefaultIds.HOME) ?: return null
        val stockSection = defaultExperience().findNode(DefaultIds.FOR_YOU_SECTION)?.second ?: return null
        val stockSource = defaultExperience().dataSources[DefaultIds.FOR_YOU_SOURCE] ?: return null

        val parents = mutableMapOf<String, Node.Container>()
        home.root.walk { node, _, ancestors -> ancestors.lastOrNull()?.let { parents[node.id] = it } }
        val ids = parents.keys + home.root.id

        val stale = listOf(OLD_LATEST_SECTION, OLD_TRENDING_SECTION).filter { it in ids }
        val current = home.root.allNodes().firstOrNull { it.id == DefaultIds.FOR_YOU_SECTION }
        val upToDate = stale.isEmpty() && current == stockSection &&
            experience.dataSources[DefaultIds.FOR_YOU_SOURCE] == stockSource
        if (upToDate) return null

        // Where the new section goes: the old one's place, else after Continue watching, else the
        // end of the Home tab (or of Home itself).
        val anchor = when {
            current != null -> current.id
            DefaultIds.CONTINUE_SECTION in parents -> DefaultIds.CONTINUE_SECTION
            else -> null
        }
        val parent = anchor?.let { parents[it] }
            ?: (home.root as? Node.Container)?.let { root ->
                if (root.kind == ContainerKind.Tabs) {
                    root.children.firstOrNull { it.id == DefaultIds.HOME_TAB } as? Node.Container
                        ?: root.children.firstOrNull() as? Node.Container
                } else {
                    root
                }
            }
            ?: return null
        val removed = stale.toSet() + listOfNotNull(current?.id)
        val remaining = parent.children.filterNot { it.id in removed }.map { it.id }
        val index = when {
            current != null -> parent.children.takeWhile { it.id != current.id }.count { it.id !in removed }
            anchor != null -> remaining.indexOf(anchor) + 1
            else -> null
        }

        val ops = buildList {
            add(PatchOp.SetDataSource(DefaultIds.FOR_YOU_SOURCE, stockSource))
            stale.forEach { add(PatchOp.Remove(it)) }
            if (current != null) {
                add(PatchOp.Remove(current.id))
            } else if (DefaultIds.FOR_YOU_LIST in ids) {
                add(PatchOp.Remove(DefaultIds.FOR_YOU_LIST))
            }
            add(PatchOp.Insert(parent.id, stockSection, index))
        }
        return Patch(ops)
    }

    /**
     * Adds Library's "Your taste" tab: the hidden videos and channels, with the actions that bring
     * them back. The two data sources are added alongside it. Screens the user removed or renamed
     * are left alone unless the tab or a source is missing.
     */
    fun yourTaste(experience: Experience): Patch? {
        val library = experience.screen(DefaultIds.LIBRARY) ?: return null
        val root = library.root as? Node.Container ?: return null
        if (root.kind != ContainerKind.Tabs) return null
        val stock = defaultExperience()
        val stockSection = stock.findNode(DefaultIds.LIBRARY_TASTE_SECTION)?.second ?: return null
        val sources = listOf(DefaultIds.LIBRARY_HIDDEN_VIDEOS_SOURCE, DefaultIds.LIBRARY_HIDDEN_CHANNELS_SOURCE)
        val current = root.children.firstOrNull { it.id == DefaultIds.LIBRARY_TASTE_SECTION }
        val sourcesPresent = sources.all { it in experience.dataSources }
        if (current == stockSection && sourcesPresent) return null

        val index = root.children.indexOfFirst { it.id == DefaultIds.LIBRARY_TASTE_SECTION }
        val ops = buildList {
            sources.forEach { name -> stock.dataSources[name]?.let { add(PatchOp.SetDataSource(name, it)) } }
            if (current != null) add(PatchOp.Remove(current.id))
            add(PatchOp.Insert(root.id, stockSection, if (index >= 0) index else root.children.size))
        }
        return Patch(ops)
    }

    /**
     * Adds the search field above Library History and the `q` screen param it writes. The history
     * source keeps its own limit, sort and filters; only the param ref is added.
     */
    fun historySearch(experience: Experience): Patch? {
        val library = experience.screen(DefaultIds.LIBRARY) ?: return null
        val stock = defaultExperience()
        val stockBar = stock.findNode(DefaultIds.LIBRARY_HISTORY_SEARCH)?.second ?: return null
        val stockSource = stock.dataSources[DefaultIds.LIBRARY_HISTORY_SOURCE] ?: return null
        val ref = "${ScreenParamRefs.PREFIX}${DefaultIds.HISTORY_QUERY_PARAM}"
        val source = experience.dataSources[DefaultIds.LIBRARY_HISTORY_SOURCE] ?: return null
        val param = library.param(DefaultIds.HISTORY_QUERY_PARAM)
        val bar = library.root.allNodes().firstOrNull { it.id == DefaultIds.LIBRARY_HISTORY_SEARCH }
        val sourcesOk = source.refs()[DefaultIds.HISTORY_QUERY_PARAM] == ref
        val stockParam = stock.screen(DefaultIds.LIBRARY)?.param(DefaultIds.HISTORY_QUERY_PARAM)
        if (param == stockParam && bar == stockBar && sourcesOk) {
            return null
        }

        val history = library.root.allNodes().firstOrNull { it.id == DefaultIds.LIBRARY_HISTORY_SECTION } as? Node.Container
            ?: return null
        val newParam = ScreenParam(DefaultIds.HISTORY_QUERY_PARAM, default = "")
        val params = library.params.filterNot { it.name == newParam.name } + newParam
        val ops = buildList {
            add(PatchOp.SetScreenParams(library.id, params))
            add(
                PatchOp.SetDataSource(
                    DefaultIds.LIBRARY_HISTORY_SOURCE,
                    source.copy(
                        params = source.params + (
                            newParam.name to kotlinx.serialization.json.buildJsonObject {
                                put("ref", kotlinx.serialization.json.JsonPrimitive(ref))
                            }
                            )
                    )
                )
            )
            if (bar != null) add(PatchOp.Remove(bar.id))
            add(PatchOp.Insert(history.id, stockBar, 0))
        }
        return Patch(ops)
    }

    /** Turns on day headings in Library History. Null when the list is gone or already grouped. */
    fun historyByDate(experience: Experience): Patch? {
        val list = experience.findNode(DefaultIds.LIBRARY_HISTORY_LIST)?.second as? Node.Component ?: return null
        if (list.component != ComponentNames.VIDEO_LIST || VideoListSpec.of(list).groupByDate) return null
        return Patch(
            listOf(
                PatchOp.SetProps(
                    list.id,
                    kotlinx.serialization.json.buildJsonObject { put("groupByDate", kotlinx.serialization.json.JsonPrimitive(true)) }
                )
            )
        )
    }

    /** Shows a folder's channels and their new videos on the Collection screen. Null when it does already, or is gone. */
    fun channelFolders(experience: Experience): Patch? {
        val root = experience.screen(DefaultIds.COLLECTION_SCREEN)?.takeIf { it.param(DefaultIds.COLLECTION_PARAM) != null }
            ?.root as? Node.Container ?: return null
        val nodes = listOf(collectionChannelList(), collectionChannelVideos())
        val sources = collectionChannelSources()
        val present = root.allNodes().map { it.id }.toSet()
        val missing = nodes.filter { it.id !in present }
        val missingSources = sources.filterKeys { it !in experience.dataSources }
        if (missing.isEmpty() && missingSources.isEmpty()) return null
        val list = root.children.indexOfFirst { it.id == DefaultIds.COLLECTION_LIST }.coerceAtLeast(0)
        return Patch(
            missingSources.map { (name, spec) -> PatchOp.SetDataSource(name, spec) } +
                missing.mapIndexed { index, node -> PatchOp.Insert(root.id, node, list + index) }
        )
    }

    const val CHANNEL_FOLDERS_SUMMARY = "Collections: folders show their channels and new videos"

    /** The screens and data sources the early demo patches added (Demo 2: tutorials, learning tracks). */
    private val DEMO_SCREENS = listOf("tutorials", "learn", "learnTrack")
    private val DEMO_SOURCES = listOf("unfinishedTutorials", "learningTracks", "trackItems")

    /**
     * Removes the demo Tutorials and Learning-tracks screens and their data sources when nothing
     * reaches them: no bottom-bar tab and no navigation from a screen that stays. A demo screen the
     * user still opens from a tab is kept, with whatever it links to. Null when there is nothing to
     * remove.
     */
    fun removeDemoScreens(experience: Experience): Patch? {
        val present = DEMO_SCREENS.filter { experience.screen(it) != null }
        if (present.isEmpty() && DEMO_SOURCES.none { it in experience.dataSources }) return null
        val tabScreens = experience.navigation.tabs.map { it.screen }.toSet() + experience.navigation.startScreen

        fun mentions(screen: Screen, name: String) =
            DefinitionJson.encodeToString(Screen.serializer(), screen).contains("\"$name\"")

        // Keep a demo screen that is a tab, or that a kept screen links to, until nothing changes.
        val kept = present.filter { it in tabScreens }.toMutableSet()
        var changed = true
        while (changed) {
            changed = false
            val keptScreens = experience.screens.filter { it.id !in present || it.id in kept }
            present.filter { it !in kept }.forEach { id ->
                if (keptScreens.any { screen -> screen.id != id && mentions(screen, id) }) changed = kept.add(id) || changed
            }
        }
        val removedScreens = present.filterNot { it in kept }
        val remaining = experience.screens.filterNot { it.id in removedScreens }
        val workflowsJson = experience.workflows.joinToString { DefinitionJson.encodeToString(Workflow.serializer(), it) }
        val removedSources = DEMO_SOURCES.filter { name ->
            name in experience.dataSources &&
                remaining.none { mentions(it, name) } &&
                !workflowsJson.contains("\"$name\"")
        }
        if (removedScreens.isEmpty() && removedSources.isEmpty()) return null
        return Patch(removedScreens.map { PatchOp.RemoveScreen(it) } + removedSources.map { PatchOp.RemoveDataSource(it) })
    }

    const val HISTORY_BY_DATE_SUMMARY = "Library: History grouped by day"

    const val DEMO_CLEANUP_SUMMARY = "Removed the unused demo Tutorials and Learning tracks screens"

    const val HISTORY_SEARCH_SUMMARY = "Library: History has a search field"

    const val YOUR_TASTE_SUMMARY = "Library: a Your taste tab lists hidden videos and channels"

    const val FOR_YOU_SUMMARY = "Home: For you is the main feed"
}
