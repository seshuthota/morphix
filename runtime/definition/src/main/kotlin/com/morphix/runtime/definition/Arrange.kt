package com.morphix.runtime.definition

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One edit a user can make by hand: ordinary patch ops with the words that describe them. */
data class ArrangeEdit(val summary: String, val ops: List<PatchOp>)

/** A section a user can arrange by hand. An edit that would leave a broken layout is null. */
data class ArrangeSection(
    val id: String,
    val title: String,
    val up: ArrangeEdit?,
    val down: ArrangeEdit?,
    val remove: ArrangeEdit?,
    /** True for a list without an end, which has to stay last: nothing below it is ever reached. */
    val staysLast: Boolean,
    /** Card style of the section's video lists; null when there are none or they differ. */
    val cardStyle: String?,
    /** Card styles to choose from; empty when the section has no list that can change. */
    val cardStyles: List<ArrangeStyle>,
)

data class ArrangeStyle(val name: String, val label: String, val edit: ArrangeEdit)

data class ArrangeGroup(val isTabs: Boolean, val sections: List<ArrangeSection>)

/**
 * What can be changed on a screen by touch. Every edit offered here has been tried against the
 * validator, so the sheet never shows a button that ends in an error.
 */
object Arrange {
    /** The sections of [screenId]: those of the tab [selectedTab] first, then the tabs themselves. */
    fun groups(experience: Experience, screenId: String, selectedTab: String? = null): List<ArrangeGroup> {
        val root = experience.screen(screenId)?.root as? Node.Container ?: return emptyList()
        val body = if (root.kind == ContainerKind.Tabs) {
            root.children.firstOrNull { it.id == selectedTab } ?: root.children.firstOrNull()
        } else {
            root
        }
        return buildList {
            (body as? Node.Container)?.let { add(ArrangeGroup(isTabs = false, sections = sections(experience, it))) }
            if (root.kind == ContainerKind.Tabs) add(ArrangeGroup(isTabs = true, sections = sections(experience, root)))
        }.filter { it.sections.isNotEmpty() }
    }

    /** Null when [title] is blank, too long or what the section is called already. */
    fun rename(experience: Experience, sectionId: String, title: String): ArrangeEdit? {
        val section = experience.findNode(sectionId)?.second as? Node.Container ?: return null
        val name = title.trim()
        if (name == section.title) return null
        return ArrangeEdit(
            "Rename ${section.title} to $name",
            listOf(PatchOp.SetProps(sectionId, buildJsonObject { put("title", name) })),
        ).takeIf { it.fits(experience) }
    }

    private fun sections(experience: Experience, parent: Node.Container): List<ArrangeSection> {
        // Other nodes, such as a search field, keep their place; sections move past them.
        val places = parent.children.withIndex().filter { (_, node) -> node is Node.Container && node.kind == ContainerKind.Section }
        val warningsNow = experience.orderWarnings()
        return places.mapIndexed { at, (_, node) ->
            val section = node as Node.Container
            val title = section.title.orEmpty()

            fun move(to: Int, where: String): ArrangeEdit? {
                val target = places.getOrNull(to)?.index ?: return null
                return ArrangeEdit("Move $title $where", listOf(PatchOp.Move(section.id, parent.id, target)))
                    .takeIf { it.fits(experience, warningsNow) }
            }
            // The outer section of a tab full of sections leaves the cards to those.
            val lists = section.components().filter {
                it.component == ComponentNames.VIDEO_LIST && VideoListSpec.of(it).layout == ListLayout.List
            }.takeIf { section.children.none { child -> child is Node.Container && child.kind == ContainerKind.Section } }.orEmpty()
            val up = move(at - 1, "up")
            ArrangeSection(
                id = section.id,
                title = title,
                up = up,
                down = move(at + 1, "down"),
                remove = ArrangeEdit("Remove $title", listOf(PatchOp.Remove(section.id))).takeIf { it.fits(experience) },
                staysLast = at > 0 && at == places.lastIndex && up == null,
                cardStyle = lists.map { styleOf(it) }.distinct().singleOrNull(),
                cardStyles = if (lists.isEmpty()) {
                    emptyList()
                } else {
                    STYLES.map { (name, label) ->
                        ArrangeStyle(
                            name,
                            label,
                            ArrangeEdit(
                                "$label cards in $title",
                                lists.map { PatchOp.SetProps(it.id, buildJsonObject { put("cardStyle", name) }) },
                            ),
                        )
                    }.filter { it.edit.fits(experience) }
                },
            )
        }
    }

    private fun styleOf(list: Node.Component): String = (list.props["cardStyle"] as? JsonPrimitive)?.content ?: "standard"

    private fun ArrangeEdit.fits(experience: Experience, maxOrderWarnings: Int = Int.MAX_VALUE): Boolean =
        when (val result = DefinitionPipeline.apply(experience, Patch(ops))) {
            is PatchResult.Rejected -> false
            is PatchResult.Applied -> maxOrderWarnings == Int.MAX_VALUE || result.experience.orderWarnings() <= maxOrderWarnings
        }

    private fun Experience.orderWarnings(): Int =
        ExperienceValidator.check(this).warnings.count { it.code == DefinitionErrorCodes.CONTENT_AFTER_PAGINATING_LIST }

    private val STYLES = listOf("feed" to "Full width", "standard" to "Standard", "compact" to "Compact")
}
