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

    const val FOR_YOU_SUMMARY = "Home: For you is the main feed"
}
