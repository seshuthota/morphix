package com.morphix.runtime.definition

/** A screen that looks different after a change. */
data class ChangedScreen(
    val id: String,
    val title: String,
    /** True when the change adds the screen. */
    val added: Boolean = false,
    /** False for a screen that needs to be told what to show, such as a channel page. */
    val opensAlone: Boolean = true,
)

/** Where in the app the difference between two definitions can be seen. */
data class ChangedPlaces(
    /** New screens first, then changed ones, each in the definition's order. */
    val screens: List<ChangedScreen> = emptyList(),
    /** Theme, tabs or content rules: visible wherever the user is. */
    val everywhere: Boolean = false,
    val videoPage: Boolean = false,
    /** Workflows, modes or collection types: they act later and draw nothing now. */
    val background: Boolean = false,
) {
    val nothingVisible: Boolean get() = screens.isEmpty() && !everywhere && !videoPage

    companion object {
        fun between(before: Experience, after: Experience): ChangedPlaces {
            val screens = after.screens.mapNotNull { screen ->
                val old = before.screen(screen.id)
                val sources = screen.root.components().mapNotNull { it.data }.toSet()
                if (old == screen && sources.all { before.dataSources[it] == after.dataSources[it] }) return@mapNotNull null
                ChangedScreen(
                    id = screen.id,
                    title = screen.title,
                    added = old == null,
                    opensAlone = screen.params.none { it.required },
                )
            }
            return ChangedPlaces(
                screens = screens.sortedByDescending { it.added },
                everywhere = before.theme != after.theme || before.navigation != after.navigation ||
                    before.contentRules != after.contentRules,
                videoPage = before.videoScreen != after.videoScreen,
                background = before.workflows != after.workflows || before.modes != after.modes ||
                    before.collectionTypes != after.collectionTypes,
            )
        }
    }
}
