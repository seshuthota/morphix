package com.morphix.runtime.definition

import com.morphix.core.api.Query
import com.morphix.core.api.SortSpec
import com.morphix.core.api.Sources
import com.morphix.core.api.VideoFilters
import com.morphix.core.api.WatchState
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * Seeded generators for property tests. [validExperience] is legal by construction (every
 * definition it returns must pass the validator); [patch] mixes legal and illegal ops so the
 * pipeline's rejection paths are exercised too.
 */
class RandomExperiences(seed: Long) {
    val random = Random(seed)

    val sourcePool: Map<String, Query> = linkedMapOf(
        "feed" to Query(Sources.FEED, sort = SortSpec("uploadedAt"), limit = 20),
        "continue" to Query(Sources.HISTORY, filters = VideoFilters(watchState = WatchState.InProgress), limit = 10),
        "search" to Query(Sources.SEARCH, params = mapOf("text" to "kotlin", "kind" to "videos"), limit = 20),
        "channel" to Query(Sources.CHANNEL_VIDEOS, params = mapOf("channel" to "@NewPipe"), limit = 20),
        "related" to Query(Sources.RELATED, params = mapOf("videoId" to "dQw4w9WgXcQ"), limit = 10),
        "history" to Query(Sources.HISTORY, limit = 50),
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
                root = container(ContainerKind.Column, depth = 1, budget, dataSources.keys.toList(), paginated, flattenable = true),
            )
        }
        val tabs = buildList {
            add(NavTab("t_start", screens.first().id, "Start", TabIcon.Home))
            add(NavTab("t_library", NativeScreens.LIBRARY, "Library", TabIcon.Library))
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
                typeScale = pick(TypeScale.entries),
            ),
            navigation = Navigation(tabs, screens.first().id),
            contentRules = ContentRules(
                hideShorts = random.nextBoolean(),
                blockedKeywords = if (random.nextBoolean()) listOf("spoiler") else emptyList(),
                blockedChannels = if (random.nextBoolean()) listOf("UC_blocked") else emptyList(),
                minDurationSec = if (random.nextInt(4) == 0) 60L else null,
            ),
            dataSources = dataSources,
            screens = screens,
        )
    }

    private class NodeBudget(var remaining: Int)

    private fun container(
        kind: ContainerKind,
        depth: Int,
        budget: NodeBudget,
        sources: List<String>,
        paginated: BooleanArray,
        flattenable: Boolean,
    ): Node.Container {
        budget.remaining--
        val children = mutableListOf<Node>()
        val childFlattenable = flattenable && kind != ContainerKind.Row && kind != ContainerKind.Grid
        val count = if (depth >= Limits.MAX_DEPTH) 0 else random.nextInt(5)
        repeat(count) {
            if (budget.remaining <= 0) return@repeat
            val makeContainer = depth < Limits.MAX_DEPTH - 1 && random.nextInt(3) == 0
            children += if (makeContainer) {
                container(pick(ContainerKind.entries), depth + 1, budget, sources, paginated, childFlattenable)
            } else {
                component(budget, sources, paginated, childFlattenable)
            }
        }
        return Node.Container(
            id = id(kind.name.lowercase()),
            kind = kind,
            title = if (kind == ContainerKind.Section) "Section ${counter}" else null,
            columns = if (kind == ContainerKind.Grid) 1 + random.nextInt(4) else null,
            children = children,
        )
    }

    private fun component(
        budget: NodeBudget,
        sources: List<String>,
        paginated: BooleanArray,
        flattenable: Boolean,
    ): Node.Component {
        budget.remaining--
        val kind = if (sources.isEmpty()) random.nextInt(3) + 1 else random.nextInt(6)
        return when (kind) {
            1 -> Node.Component(id("text"), ComponentNames.TEXT, randomProps(ComponentRegistry.text))
            2 -> Node.Component(id("spacer"), ComponentNames.SPACER, randomProps(ComponentRegistry.spacer))
            3 -> Node.Component(id("search"), ComponentNames.SEARCH_BAR, randomProps(ComponentRegistry.searchBar))
            else -> {
                val props = randomProps(ComponentRegistry.videoList).toMutableMap()
                val carousel = (props["layout"] as? JsonPrimitive)?.content == "carousel"
                val paginate = flattenable && !carousel && !paginated[0] && random.nextBoolean()
                if (paginate) paginated[0] = true
                props["paginate"] = JsonPrimitive(paginate)
                Node.Component(
                    id = id("list"),
                    component = ComponentNames.VIDEO_LIST,
                    props = JsonObject(props),
                    data = pick(sources),
                    onItemClick = if (random.nextInt(4) == 0) {
                        ActionSpec("openChannel", buildJsonObject { put("url", buildJsonObject { put("ref", "item.channelUrl") }) })
                    } else {
                        null
                    },
                )
            }
        }
    }

    /** A random legal value for a subset of the descriptor's props. */
    fun randomProps(descriptor: ComponentDescriptor): JsonObject = JsonObject(
        descriptor.props.filter { random.nextBoolean() }.mapNotNull { prop ->
            randomValue(prop.type)?.let { prop.name to it }
        }.toMap(),
    )

    private fun randomValue(type: PropType): JsonElement? = when (type) {
        PropType.Bool -> JsonPrimitive(random.nextBoolean())
        is PropType.IntRange -> JsonPrimitive(type.min + random.nextInt(type.max - type.min + 1))
        is PropType.Enum -> JsonPrimitive(pick(type.values))
        is PropType.Text -> JsonPrimitive(pick(listOf("", "Hello", "A longer line of text to wrap", "x".repeat(type.maxLength))))
        is PropType.LabelledAction -> buildJsonObject {
            put("label", "Open library")
            put("action", buildJsonObject {
                put("action", "navigate")
                put("args", buildJsonObject { put("screen", NativeScreens.LIBRARY) })
            })
        }
    }

    /** A random patch against [experience]: plausible ops, some deliberately wrong. */
    fun patch(experience: Experience): Patch {
        val nodes = experience.allNodes()
        val containers = nodes.filterIsInstance<Node.Container>()
        val components = nodes.filterIsInstance<Node.Component>()
        val anyId = { if (nodes.isEmpty() || random.nextInt(8) == 0) "ghost_${random.nextInt(9)}" else pick(nodes).id }
        val ops = List(1 + random.nextInt(3)) {
            when (random.nextInt(11)) {
                0 -> PatchOp.SetProps(
                    if (components.isEmpty()) anyId() else pick(components).id,
                    randomProps(pick(ComponentRegistry.components)),
                )
                1 -> PatchOp.Insert(
                    if (containers.isEmpty()) anyId() else pick(containers).id,
                    component(NodeBudget(1), experience.dataSources.keys.toList(), BooleanArray(1), flattenable = false)
                        .let { it.copy(id = "n${random.nextInt(100_000)}") },
                    random.nextInt(-2, 6),
                )
                2 -> PatchOp.Move(anyId(), if (containers.isEmpty()) anyId() else pick(containers).id, random.nextInt(-1, 5))
                3 -> PatchOp.Remove(anyId())
                4 -> PatchOp.SetTheme(buildJsonObject { put("mode", pick(listOf("dark", "light", "system", "neon"))) })
                5 -> PatchOp.SetContentRules(buildJsonObject { put("hideShorts", random.nextBoolean()) })
                6 -> PatchOp.SetDataSource(pick(sourcePool.keys.toList()), pick(sourcePool.values.toList()))
                7 -> PatchOp.RemoveDataSource(pick(sourcePool.keys.toList()))
                8 -> PatchOp.AddScreen(
                    Screen("s${random.nextInt(1000)}", "Added", Node.Container("r${random.nextInt(100_000)}", ContainerKind.Column)),
                )
                9 -> PatchOp.RemoveScreen(if (experience.screens.isEmpty()) "ghost" else pick(experience.screens).id)
                else -> PatchOp.SetProps(
                    if (containers.isEmpty()) anyId() else pick(containers).id,
                    buildJsonObject { put("title", pick(listOf("New title", ""))) },
                )
            }
        }
        return Patch(ops)
    }
}
