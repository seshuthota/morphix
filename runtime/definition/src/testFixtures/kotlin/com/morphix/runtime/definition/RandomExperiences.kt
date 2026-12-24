package com.morphix.runtime.definition

import com.morphix.core.api.RowType
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import kotlin.random.Random
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Seeded generators for property tests. [validExperience] is legal by construction (every
 * definition it returns must pass the validator); [patch] mixes legal and illegal ops so the
 * pipeline's rejection paths are exercised too.
 */
class RandomExperiences(seed: Long) {
    val random = Random(seed)

    val sourcePool: Map<String, QuerySpec> = linkedMapOf(
        "feed" to QuerySpec.of(Sources.FEED, sort = SortSpec("uploadedAt"), limit = 20),
        "continue" to QuerySpec.of(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.InProgress), limit = 10),
        "search" to QuerySpec.of(Sources.SEARCH, params = mapOf("text" to "kotlin", "kind" to "videos"), limit = 20),
        "channel" to QuerySpec.of(Sources.CHANNEL_VIDEOS, params = mapOf("channel" to "@NewPipe"), limit = 20),
        "related" to QuerySpec.of(Sources.RELATED, params = mapOf("videoId" to "dQw4w9WgXcQ"), limit = 10),
        "history" to QuerySpec.of(Sources.HISTORY, limit = 50),
        "subscriptions" to QuerySpec.of(Sources.SUBSCRIPTIONS, limit = 50),
        "collections" to QuerySpec.of(Sources.COLLECTIONS, limit = 50)
    )

    private var counter = 0

    private fun id(prefix: String) = "${prefix}_${counter++}"

    private fun <T> pick(list: List<T>): T = list[random.nextInt(list.size)]

    fun validExperience(): Experience {
        counter = 0
        val sourceNames = sourcePool.keys.shuffled(random).take(1 + random.nextInt(sourcePool.size))
        val dataSources = sourceNames.associateWith { sourcePool.getValue(it) }
        val screenCount = 1 + random.nextInt(3)
        val screens = (0 until screenCount).map { index ->
            val budget = NodeBudget(5 + random.nextInt(30))
            val paginated = BooleanArray(1)
            Screen(
                id = "screen$index",
                title = "Screen $index",
                params = if (index == 1) listOf(ScreenParam("p")) else emptyList(),
                root = container(ContainerKind.Column, depth = 1, budget, dataSources.keys.toList(), paginated, flattenable = true)
            )
        }
        val tabs = buildList {
            add(NavTab("t_start", screens.first().id, "Start", TabIcon.Home))
            add(NavTab("t_library", screens.first().id, "Library", TabIcon.Library))
            if (random.nextBoolean()) add(NavTab("t_search", NativeScreens.SEARCH, "Search", TabIcon.Search))
            screens.drop(1).take(2).forEach { add(NavTab("t_${it.id}", it.id, it.title.take(20), pick(TabIcon.entries))) }
        }.shuffled(random)
        return Experience(
            theme = ThemeSpec(
                mode = pick(ThemeMode.entries),
                dynamicColor = random.nextBoolean(),
                seedColor = if (random.nextBoolean()) "#%06X".format(random.nextInt(0x1000000)) else null,
                density = pick(Density.entries),
                cornerRadius = pick(CornerRadius.entries),
                typeScale = pick(TypeScale.entries)
            ),
            navigation = Navigation(tabs, screens.first().id),
            contentRules = ContentRules(
                hideShorts = random.nextBoolean(),
                blockedKeywords = if (random.nextBoolean()) listOf("spoiler") else emptyList(),
                blockedChannels = if (random.nextBoolean()) listOf("UC_blocked") else emptyList(),
                minDurationSec = if (random.nextInt(4) == 0) 60L else null
            ),
            dataSources = dataSources,
            screens = screens,
            workflows = List(random.nextInt(3)) { index -> randomWorkflow("wf$index") }
        )
    }

    private fun randomWorkflow(id: String): Workflow = when (random.nextInt(3)) {
        0 -> Workflow(
            id = id,
            name = "Continue",
            trigger = WorkflowTrigger("playback.completed"),
            conditions = listOf(WorkflowCondition.SettingEnabled(WorkflowSettingsKeys.AUTOPLAY_NEXT)),
            actions = listOf(
                ActionSpec(
                    "history.markCompleted",
                    buildJsonObject { put("videoId", buildJsonObject { put("ref", "event.videoId") }) }
                )
            )
        )

        1 -> Workflow(
            id = id,
            name = "Refresh",
            trigger = WorkflowTrigger("collection.changed"),
            actions = listOf(ActionSpec("feed.refresh"))
        )

        else -> Workflow(
            id = id,
            name = "Message",
            trigger = WorkflowTrigger("screen.opened"),
            actions = listOf(
                ActionSpec(
                    "showMessage",
                    buildJsonObject { put("text", "Screen ${'$'}id") }
                )
            )
        )
    }

    private class NodeBudget(var remaining: Int)

    private fun container(
        kind: ContainerKind,
        depth: Int,
        budget: NodeBudget,
        sources: List<String>,
        paginated: BooleanArray,
        flattenable: Boolean
    ): Node.Container {
        budget.remaining--
        val children = mutableListOf<Node>()
        val childFlattenable = flattenable && kind != ContainerKind.Row && kind != ContainerKind.Grid
        val count = if (depth >= Limits.MAX_DEPTH) 0 else random.nextInt(5)
        repeat(count) {
            if (budget.remaining <= 0) return@repeat
            val makeContainer = depth < Limits.MAX_DEPTH - 1 && random.nextInt(3) == 0
            children += if (makeContainer) {
                container(
                    pick(
                        ContainerKind.entries.filter {
                            it != ContainerKind.Tabs
                        }
                    ),
                    depth + 1,
                    budget,
                    sources,
                    paginated,
                    childFlattenable
                )
            } else {
                component(budget, sources, paginated, childFlattenable)
            }
        }
        return Node.Container(
            id = id(kind.name.lowercase()),
            kind = kind,
            title = if (kind == ContainerKind.Section) "Section $counter" else null,
            columns = if (kind == ContainerKind.Grid) 1 + random.nextInt(4) else null,
            children = children
        )
    }

    private fun component(budget: NodeBudget, sources: List<String>, paginated: BooleanArray, flattenable: Boolean): Node.Component {
        budget.remaining--
        val kind = if (sources.isEmpty()) random.nextInt(2) + 1 else random.nextInt(8)
        return when (kind) {
            1 -> Node.Component(id("text"), ComponentNames.TEXT, randomProps(ComponentRegistry.text))

            2 -> Node.Component(id("spacer"), ComponentNames.SPACER, randomProps(ComponentRegistry.spacer))

            3 -> Node.Component(id("search"), ComponentNames.SEARCH_BAR, randomProps(ComponentRegistry.searchBar))

            5 -> Node.Component(id("stat"), ComponentNames.STAT, randomProps(ComponentRegistry.stat), data = pick(sources))

            6 -> Node.Component(id("hint"), ComponentNames.EMPTY_HINT, randomProps(ComponentRegistry.emptyHint), data = pick(sources))

            7 -> Node.Component(
                id("button"),
                ComponentNames.BUTTON,
                JsonObject(
                    randomProps(ComponentRegistry.button).toMutableMap().apply {
                        if ("action" !in this) put("action", navigateToSettings())
                    }
                )
            )

            else -> {
                val source = pick(sources)
                when (rowTypeOf(source)) {
                    RowType.Channel -> Node.Component(
                        id = id("channels"),
                        component = ComponentNames.CHANNEL_LIST,
                        props = paged(ComponentRegistry.channelList, paginated, flattenable),
                        data = source
                    )

                    RowType.Playlist -> Node.Component(
                        id = id("playlists"),
                        component = ComponentNames.PLAYLIST_LIST,
                        props = paged(ComponentRegistry.playlistList, paginated, flattenable),
                        data = source
                    )

                    RowType.Collection -> Node.Component(
                        id = id("collections"),
                        component = ComponentNames.COLLECTION_LIST,
                        props = randomProps(ComponentRegistry.collectionList),
                        data = source
                    )

                    else -> {
                        Node.Component(
                            id = id("list"),
                            component = ComponentNames.VIDEO_LIST,
                            props = paged(ComponentRegistry.videoList, paginated, flattenable),
                            data = source,
                            onItemClick = if (random.nextInt(4) == 0) {
                                ActionSpec("openChannel", buildJsonObject { put("url", buildJsonObject { put("ref", "item.channelUrl") }) })
                            } else {
                                null
                            },
                            itemActions = if (random.nextInt(4) == 0) {
                                listOf(
                                    ItemAction(
                                        "Open channel",
                                        ActionSpec(
                                            "openChannel",
                                            buildJsonObject {
                                                put("url", buildJsonObject { put("ref", "item.channelUrl") })
                                            }
                                        )
                                    )
                                )
                            } else {
                                emptyList()
                            }
                        )
                    }
                }
            }
        }
    }

    /** Random props of a list, with `paginate` only where the validator allows one. */
    private fun paged(descriptor: ComponentDescriptor, paginated: BooleanArray, flattenable: Boolean): JsonObject {
        val props = randomProps(descriptor).toMutableMap()
        val carousel = (props["layout"] as? JsonPrimitive)?.content == "carousel"
        val paginate = flattenable && !carousel && !paginated[0] && random.nextBoolean()
        if (paginate) paginated[0] = true
        props["paginate"] = JsonPrimitive(paginate)
        return JsonObject(props)
    }

    private fun rowTypeOf(sourceName: String): RowType = when (sourcePool.getValue(sourceName).source) {
        Sources.SUBSCRIPTIONS -> RowType.Channel
        Sources.COLLECTIONS -> RowType.Collection
        Sources.SEARCH -> listOf(RowType.Channel, RowType.Playlist, RowType.Video).random(random)
        else -> RowType.Video
    }

    /** A random legal value for a subset of the descriptor's props. */
    fun randomProps(descriptor: ComponentDescriptor): JsonObject = JsonObject(
        // `writes` names a screen param, so a random one would almost never resolve; `noteField`
        // is legal only on a collection-bound list, which a random binding rarely is.
        descriptor.props.filter { it.name !in setOf("writes", "noteField", "measure") && random.nextBoolean() }.mapNotNull { prop ->
            randomValue(prop.type)?.let { prop.name to it }
        }.toMap()
    )

    private fun randomValue(type: PropType): JsonElement? = when (type) {
        PropType.Bool -> JsonPrimitive(random.nextBoolean())

        is PropType.IntRange -> JsonPrimitive(type.min + random.nextInt(type.max - type.min + 1))

        is PropType.Enum -> JsonPrimitive(pick(type.values))

        is PropType.Text -> JsonPrimitive(pick(listOf("", "Hello", "A longer line of text to wrap", "x".repeat(type.maxLength))))

        is PropType.LabelledAction -> buildJsonObject {
            put("label", "Open settings")
            put("action", navigateToSettings())
        }

        PropType.Action -> navigateToSettings()

        is PropType.Choices -> kotlinx.serialization.json.JsonArray(
            (1..type.minItems).map { i ->
                buildJsonObject {
                    put("label", "Option $i")
                    put("value", "v$i")
                }
            }
        )
    }

    private fun navigateToSettings() = buildJsonObject {
        put("action", "navigate")
        put("args", buildJsonObject { put("screen", NativeScreens.SETTINGS) })
    }

    /** A random patch against [experience]: plausible ops, some deliberately wrong. */
    fun patch(experience: Experience): Patch {
        val nodes = experience.allNodes()
        val containers = nodes.filterIsInstance<Node.Container>()
        val components = nodes.filterIsInstance<Node.Component>()
        val anyId = { if (nodes.isEmpty() || random.nextInt(8) == 0) "ghost_${random.nextInt(9)}" else pick(nodes).id }
        val ops = List(1 + random.nextInt(3)) {
            when (random.nextInt(16)) {
                0 -> PatchOp.SetProps(
                    if (components.isEmpty()) anyId() else pick(components).id,
                    randomProps(pick(ComponentRegistry.components))
                )

                1 -> PatchOp.Insert(
                    if (containers.isEmpty()) anyId() else pick(containers).id,
                    component(NodeBudget(1), experience.dataSources.keys.toList(), BooleanArray(1), flattenable = false)
                        .let { it.copy(id = "n${random.nextInt(100_000)}") },
                    random.nextInt(-2, 6)
                )

                2 -> PatchOp.Move(anyId(), if (containers.isEmpty()) anyId() else pick(containers).id, random.nextInt(-1, 5))

                3 -> PatchOp.Remove(anyId())

                4 -> PatchOp.SetTheme(buildJsonObject { put("mode", pick(listOf("dark", "light", "system", "neon"))) })

                5 -> PatchOp.SetContentRules(buildJsonObject { put("hideShorts", random.nextBoolean()) })

                6 -> PatchOp.SetDataSource(pick(sourcePool.keys.toList()), pick(sourcePool.values.toList()))

                7 -> PatchOp.RemoveDataSource(pick(sourcePool.keys.toList()))

                8 -> PatchOp.AddScreen(
                    Screen("s${random.nextInt(1000)}", "Added", root = Node.Container("r${random.nextInt(100_000)}", ContainerKind.Column))
                )

                9 -> PatchOp.RemoveScreen(if (experience.screens.isEmpty()) "ghost" else pick(experience.screens).id)

                10 -> PatchOp.SetVideoScreen(
                    buildJsonObject {
                        put("player", buildJsonObject { put("defaultSpeed", pick(listOf(0.5, 1.0, 1.5, 2.0))) })
                    }
                )

                11 -> PatchOp.UpsertCollectionType(
                    CollectionType(
                        id = "type${random.nextInt(1000)}",
                        name = "Type",
                        fields = listOf(CollectionField("field${random.nextInt(1000)}", pick(CollectionFieldType.entries)))
                    )
                )

                12 -> PatchOp.RemoveCollectionType(
                    if (experience.collectionTypes.isEmpty()) "ghost" else pick(experience.collectionTypes).id
                )

                13 -> PatchOp.UpsertWorkflow(randomWorkflow("w${random.nextInt(100_000)}"))

                14 -> PatchOp.RemoveWorkflow(if (experience.workflows.isEmpty()) "ghost" else pick(experience.workflows).id)

                else -> PatchOp.SetProps(
                    if (containers.isEmpty()) anyId() else pick(containers).id,
                    buildJsonObject { put("title", pick(listOf("New title", ""))) }
                )
            }
        }
        return Patch(ops)
    }
}
