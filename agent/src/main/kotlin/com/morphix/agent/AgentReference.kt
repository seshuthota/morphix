package com.morphix.agent

import com.morphix.core.api.CapabilityCatalog
import com.morphix.core.api.ParamCapability
import com.morphix.runtime.definition.DefaultIds
import com.morphix.runtime.definition.JsonSchemaGenerator
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The short references the model reads through `get_capabilities`. They are plain text, one line
 * per item, generated from the catalog and the schema wherever possible, so they cannot fall out
 * of step with what the validator accepts. The full JSON Schema of one item stays available as
 * `schema:<Name>` for the rare detail a line leaves out.
 *
 * Why text and not JSON Schema: a small model pays for every character on every turn. The raw
 * schemas cost about 30k characters for a workspace; these lines cost a fraction of that and say
 * the same things a model needs to write a valid op.
 */
internal object AgentReference {

    /** Every source on one line: kind, rows, params, sorts, limit and what it is. */
    fun sources(catalog: CapabilityCatalog): String = buildString {
        appendLine("Sources for a query {\"source\",\"params\",\"filters\",\"sort\":{\"field\",\"descending\"},\"limit\"}:")
        catalog.sources.forEach { source ->
            append("- ").append(source.name)
            append(" (").append(source.kind.name.lowercase()).append(", ")
            append(source.rowTypes.joinToString("/") { it.name.lowercase() }).append(" rows")
            append(", limit ≤ ").append(source.maxLimit).append(")")
            if (source.requiredParams.isNotEmpty()) append(" params: ").append(source.requiredParams.joinToString())
            if (source.optionalParams.isNotEmpty()) append(" optional params: ").append(source.optionalParams.joinToString())
            if (source.sorts.isNotEmpty()) append(" sort: ").append(source.sorts.joinToString("|") { it.field })
            if (source.allowsFieldSort) append("|<item field>")
            val filters = source.filters.map { it.name }
            when {
                filters.isEmpty() -> append(" no filters")
                "fieldEquals" in filters -> append(" filters: video filters + fieldEquals")
                "uploadedWithinDays" !in filters -> append(" filters: video filters except uploadedWithinDays")
                else -> append(" filters: video filters")
            }
            append(". ").appendLine(firstSentence(source.description))
        }
        val filters = catalog.sources.flatMap { it.filters }.distinctBy { it.name }
        appendLine("Video filters:")
        filters.forEach { appendLine("- ${it.name}: ${it.description}") }
        append(
            "Examples: {\"source\":\"history\",\"params\":{\"q\":\"rust\"},\"limit\":20} (watched videos about rust); " +
                "{\"source\":\"collection\",\"params\":{\"collectionId\":\"rust-learning\"},\"filters\":{\"fieldEquals\":" +
                "{\"status\":\"done\"}}}; {\"source\":\"search\",\"params\":{\"text\":\"rust tutorial\"},\"limit\":10}.\n" +
                "Liked videos: {\"source\":\"collection\",\"params\":{\"collectionId\":\"liked\"},\"sort\":{\"field\":\"addedAt\"}}; " +
                "built in, and every kind of video: for one kind (liked music) read get_capabilities(events).\n" +
                "\"hold\":\"day\" keeps the first result until 4 in the morning, so three picks a day is " +
                "{\"source\":\"recommended\",\"limit\":3,\"hold\":\"day\"}. " +
                "A folder of channels is a collection filled with collection.addChannels, which its own screen shows; new videos of its " +
                "channels anywhere else, if followed: {\"source\":\"feed\",\"filters\":{\"channelInCollection\":\"tech\"}}.\n" +
                "Chapters: {\"source\":\"chapters\",\"params\":{\"videoId\":\"user.nowPlaying\"}}.\n" +
                "How much was watched: {\"source\":\"watchDays\",\"params\":{\"period\":\"week\"}} for Stat measure watchTime or " +
                "streak and for DayBars; with filters (inCollection, titleContainsAny) only videos that match count. Top channels: " +
                "watchedChannels. What was watched this week: history with params.period, never without. It counts from " +
                "the day the app began to record it. A number is always a Stat, never typed into a text.",
        )
    }

    /**
     * The names a model must know exist before it decides something is impossible: every core action,
     * workflow event and list filter, generated so the prompt cannot fall behind the catalog. The
     * details stay behind get_capabilities. Actions that propose_changes spells out are not named again.
     */
    fun names(catalog: CapabilityCatalog): String = buildString {
        appendLine(
            "Sources: " + catalog.sources.joinToString { source ->
                val params = source.requiredParams + source.optionalParams.map { "$it?" }
                if (params.isEmpty()) source.name else "${source.name}(${params.joinToString(",")})"
            } + ".",
        )
        val others = catalog.actions.map { it.name }.filterNot { it in AgentTools.PROPOSED_ACTIONS }
        appendLine("Workflow and button actions: the ones propose_changes lists, and ${grouped(others)}.")
        appendLine("Workflow events: ${grouped(catalog.events.map { it.name })}.")
        append("List filters: ${catalog.sources.flatMap { it.filters }.map { it.name }.distinct().joinToString()}.")
    }

    /** `queue.add, queue.skip, play` as `queue.{add,skip}, play`: the same names in fewer characters. */
    internal fun grouped(names: List<String>): String =
        names.groupBy { it.substringBefore('.', "") }.flatMap { (area, group) ->
            if (area.isEmpty() || group.size < 2) group else listOf("$area.{${group.joinToString(",") { it.substringAfter('.') }}}")
        }.joinToString()

    /** Components and containers with their props, generated from the patch schema. */
    fun components(catalog: CapabilityCatalog): String = buildString {
        val defs = defs(catalog)
        appendLine("Containers {\"type\":\"container\",\"id\",\"kind\",\"title\"?,\"children\":[...]}:")
        appendLine((defs["Container"] as? JsonObject)?.text("description").orEmpty())
        appendLine(
            "Components {\"type\":\"component\",\"id\",\"component\",\"props\":{...},\"data\":\"<data source name>\"," +
                "\"itemActions\"?:[...]}:",
        )
        defs.filterKeys { it.startsWith(COMPONENT_PREFIX) }.forEach { (name, schema) ->
            val component = schema as? JsonObject ?: return@forEach
            val properties = component["properties"] as? JsonObject
            val props = (properties?.get("props") as? JsonObject)?.get("properties") as? JsonObject
            append("- ").append(name.removePrefix(COMPONENT_PREFIX))
            val data = (properties?.get("data") as? JsonObject)?.text("description")
            if (data != null) append(" (data: ").append(data.removePrefix("Name of a ").removeSuffix(".")).append(")")
            append(": ").append(firstSentence(component.text("description").orEmpty()))
            if (!props.isNullOrEmpty()) {
                append(" props: ")
                append(props.entries.joinToString("; ") { (key, value) -> "$key ${type(value as? JsonObject)}" })
            }
            appendLine()
        }
        append("Read schema:Component_<Name> for one component's prop descriptions.")
    }

    /** Core actions for workflows, item actions and buttons. */
    fun actions(catalog: CapabilityCatalog): String = buildString {
        appendLine("Core actions for workflows, item actions and buttons, as {\"action\":\"<name>\",\"args\":{...}}:")
        catalog.actions.forEach { action ->
            append("- ").append(action.name)
            append("(").append(action.params.joinToString { param(it) }).append(")")
            append(": ").appendLine(firstSentence(action.description))
        }
        append("Args may read the event or the tapped row: {\"ref\":\"event.videoId\"}, {\"ref\":\"item.id\"}.")
    }

    /** Workflow events with their payload. */
    fun events(catalog: CapabilityCatalog): String = buildString {
        appendLine("Workflow events (trigger.event) and what {\"ref\":\"event.<key>\"} can read:")
        catalog.events.forEach { event ->
            append("- ").append(event.name)
            append(" {").append(event.payload.joinToString { param(it) }).append("}")
            append(": ").appendLine(firstSentence(event.description))
        }
        append(
            "Conditions: inCollectionOfType(type), inCollection(collectionId), fieldEquals(key,value), " +
                "changeIs(change), countAtLeast(count), watchStateIs(state), notInAnyCollection, " +
                "settingEnabled(key), moment(when), videoMatches(match).\n" +
                "moment: {\"condition\":\"moment\",\"when\":{\"network\":\"mobile\"}}; when has from and to (HH:mm), days, " +
                "network wifi|mobile, screen on|off.\n" +
                "videoMatches: {\"condition\":\"videoMatches\",\"match\":{\"about\":[\"podcast\"]}}; match has about (words in the " +
                "title, channel or topic), channels, channelSet, durationMinSec, durationMaxSec, uploadedWithinDays.\n" +
                "\"When I add a video to X\" is collection.changed with inCollection X and changeIs itemAdded.\n" +
                "\"When I finish or have watched a video\" is video.finished; what plays next needs playback.completed.\n" +
                "Liking is the thumbs-up the user taps, never you. \"My liked music\" is a new empty collection that a workflow " +
                "fills: video.liked, videoMatches music, collection.addItem.\n" +
                "\"Watch later\" is a Morphix collection, created if missing; say once it is not YouTube's list.\n" +
                "What a workflow does to one kind of video must end with it: player.speed does, player.audioOnly only with " +
                "\"scope\":\"video\". Skip sponsors already skips every marked kind in every video, unless the user turned " +
                "automatic skipping off; say so when you turn it on for player.skipSegments.\n" +
                "\"Notify me when a channel I follow uploads\" is channel.uploaded with notify {title: event.title, text: " +
                "event.channelName, videoId: event.videoId}; for some channels add inCollection (a folder) or videoMatches channels.\n" +
                "\"If I skip a channel three times\" is video.skipped, countAtLeast 3, recommendations.hideChannel {channelId, " +
                "channelName}; that hides it from For you only, so say so.\n" +
                "part.finished is one lesson done; playNextInCollection {afterItemId: event.itemId} plays the next " +
                "while that video still plays.",
        )
    }

    /**
     * The patch ops, their shapes and the conventions that make a change come out right. This is
     * the one hand-written reference; `ProposalPartsTest` checks that it names every op the engine knows.
     */
    val PATCH: String = """
        Ops for propose_changes "ops" (each {"op":"<name>",...}). Ids are yours: lowercase, letters, digits, _ or -.
        Spaces: a topic workspace in ONE op
        - add_space {"space":{"id":"rust","title":"Rust learning","topic":"rust","search":"rust programming tutorial","icon":"school","sections":[...]}}
          builds its tab, screen, data sources, collections and workflow; it fills the lessons with "fill" (default 8)
          videos found by searching "search", and Explore shows more from that search. Write "search" so it names
          only this subject: "rust" alone also finds the game. Sections, in screen order:
          ${SpaceBlock.menu()}.
          Add other ops after it in the same or a later call to change any piece.
        - add_feed  a feed about a subject, new or changed: read get_capabilities(feed) first
        - add_path  a learning path, topics in order with videos for each: call find_lessons first, it explains the op
        Layout
        - add_screen {"screen":{"id","title","root":<container>}}  a screen's root is a container
        - insert {"parentId":"<container id>","node":<node>,"index"?:0}  never under "screens"
        - set_props {"id":"<node id>","props":{...}}   move {"id","parentId","index"}   remove {"id"}   remove_screen {"id"}
        - Node: {"type":"container","id","kind":"column|row|grid|section|tabs","title"?,"children":[...]} or
          {"type":"component","id","component":"VideoList","props":{...},"data":"<data source>","itemActions"?:[...]}
          A section is a titled group; a tabs container (screen root only) holds 2-5 sections.
        Data
        - set_data_source {"name":"<name>","query":{"source":"history","params":{},"filters":{},"limit":20}}
          A list's row count is the query limit; "unwatched" or "under 10 minutes" are filters.  remove_data_source {"name"}
        - tune_feed  more, less or one in N of something in For you: read get_capabilities(feed) first
        - upsert_collection_type {"collectionType":{"id","name","fields":[{"key","type":"text|int|bool|enum","values"?:[...]}]}}
          remove_collection_type {"id"}
        Navigation
        - add_tab {"tab":{"screen":"<screen id>","label":"Rust","icon":"school"},"index"?:n}  adds one tab, keeps the rest
        - remove_tab {"id":"<tab id>"}  keeps the rest and a valid start screen
        - set_navigation {"navigation":{"labels":"always|selected|never","startScreen":"<screen id>"}}
          (set_navigation with "tabs" replaces every tab; prefer add_tab/remove_tab)
          Icons: home, search, library, list, star, favorite, person, settings, trending, subscriptions,
          history, explore, bookmark, school, music, game, playlist, clock.
        Look and behaviour
        - set_theme {"theme":{"mode":"dark|light|system","dynamicColor":false,"seedColor":"#RRGGBB",
          "colorStyle":"tonal|vibrant|expressive|neutral|monochrome|contrast","cornerRadius":"none|small|medium|large",
          "fontFamily":"sans|serif|mono","pureBlack":true,"cardSurface":"flat|tonal|outlined",
          "density":"compact|comfortable","typeScale":"small|default|large"}}  only the keys to change.
          With seedColor or colorStyle also set dynamicColor false. "Rounded corners" means large.
          pureBlack only shows in dark mode. Card outline or background is cardSurface, never a VideoList prop.
        - set_content_rules {"rules":{"hideShorts":true,"hideAllCapsTitles":true}}
        - set_video_screen {"videoScreen":{"sections":["player","info","description","chapters","comments","related"],
          "player":{"defaultSpeed":1.5,"doubleTapSeekSec":10,"holdSpeed":2,"shortsPlayer":false},"showLikeCounts":false}}
          sections replaces, player merges. Distraction-free: player, info, description.
        Workflows
        - upsert_workflow {"workflow":{"id","name","trigger":{"event":"playback.completed"},
          "conditions":[{"condition":"inCollectionOfType","type":"<collection type id>"}],
          "actions":[{"action":"item.setField","args":{"collectionId":{"ref":"event.collectionId"},
          "videoId":{"ref":"event.videoId"},"key":"status","value":"done"}}]}}
          One event, fixed conditions, 1-5 core actions; "enabled":false turns one off.  remove_workflow {"id"}
          No time trigger. See get_capabilities(events), (actions).
        - set_mode, remove_mode  at some hours, days: read get_capabilities(modes) first
        Conventions
        - autoplayNext and autoplayRelated workflows already exist: change, disable or remove them, never duplicate.
        - Collections and items are actions, never ops.
        - A list's item menu is set in place: set_props {"id":"<list id>","props":{"itemActions":[...]}} replaces
          the menu (keep the entries it has, at most three). set_props also sets data and onItemClick. Never
          remove a list or screen to change it.
          {"label":"Play next","action":{"action":"queue.playNext","args":{"videoId":{"ref":"item.id"}}}}
        - For you is the "recommended" source. A "compact list" is VideoList cardStyle compact; theme density
          compact is tighter spacing for the whole app.
        - Learning progress is CollectionProgress over a collection data source: completed of total.
    """.trimIndent()

    /** Feed rules and live values, apart from [PATCH] so only a request about a feed pays for them. */
    val FEED: String = """
        A feed about a subject ("latest AI research", "a Formula 1 feed"), new or changed, is ONE op:
        - add_feed {"feed":{"id":"rust","title":"Rust programming","label":"Rust","icon":"explore",
          "searches":["rust programming language","rust language news","rust async tokio"],"channels":["<id or name>"],
          "uploaded":"month","filters"?:{...},"place"?:"tab|home"}}  makes its data source, list and place:
          tab (default) is a tab of its own in the row at the top; home puts it on the Home screen. For a feed made this way before, the same id changes what it finds.
        - searches: 3-5 different sides of the subject, in words its own videos use ("new AI paper explained", not "AI
          research", which finds headlines). Each names the subject alone: "rust" is also a game.
        - channels: followed or not, only ones that keep to the subject. uploaded: week for news, month (default), year
          for slow subjects; older ones fill in. Add no filter the user did not ask for. An age they set ("nothing older than a week"): filters {"uploadedWithinDays":7}.
        - First look once: preview_query {"query":{"source":"topic","params":{"searches":"a|b|c","channels":"x|y"}},"sample":15}.
          If titles are off the subject, change those searches; add the channels that fit best. Then add_feed with the summary.
          No Shorts are in it. The feed source holds followed channels only.
        Rules set how much of For you something takes; they hide nothing. "No", "hide" and "only" are filters or
        content rules instead.
        - tune_feed {"name":"${DefaultIds.FOR_YOU_SOURCE}","rules":[<rule>],"remove"?:["<rule id>"]}  adds or replaces rules by id and
          keeps the others. name is a data source whose source is recommended.
        - Rule: {"id":"less_news","match":{"about":["news","politics","election"]},"amount":"less"}
          amount less is at most 1 in 10, more is at least 4 in 10. Or "every":6 instead of amount: one in six,
          which is one for every five others.
        - match (all given must hold): about (whole words in the title, channel or topic; more and every also
          search the first), channels ["<name>"], channelSet, durationMinSec, durationMaxSec, uploadedWithinDays.
        - "from":{"source":"trending","params":{"category":"music"}} (or search with "text") adds videos from there:
          {"id":"music","from":{"source":"trending","params":{"category":"music"}},"every":6}
        - For more of a subject give "from" the topic source, and in about only words that mean nothing else:
          {"id":"more_rust","match":{"about":["rust programming","rustlang"]},"amount":"more",
          "from":{"source":"topic","params":{"searches":"rust programming language|rust language project"}}}
        - The result says how many of the first videos match. Name that share in the summary, not more.
        Lists that follow the user by themselves; never copy ids or channel names from their history:
        - filters {"channelSet":"mostWatched|neverWatched|subscribed"} on any video source, so long videos from the
          channels they watch most are {"source":"recommended","filters":{"channelSet":"mostWatched","durationMinSec":1200}}
        - {"source":"related","params":{"videoId":"user.lastFinishedVideo"}}: like the last video they finished.
    """.trimIndent()

    /** Changing a learning path; the tool adds the paths there are. */
    val PATHS: String = """
        A new path: find_lessons, then add_path (it explains the op). To change one, send the whole path as it should be:
        - ${PathBlock.CHANGE_EXAMPLE}
        A topic by its title alone keeps its videos and place in this order; a topic left out goes with its videos; videoIds
        replace a topic's videos (ids below, or from find_lessons). A topic split, joined or renamed needs its videoIds.
        - "I know the basics": leave out the topics they know. "Shorter": leave out what the rest does not build on, and keep
          the best video of the others. "Swap this video", "harder", "add X": find_lessons for only those topics first.
        - All a request wants of one path is ONE change_path op, sent with the summary.
        - Keep what they already watched unless they ask. Say in the summary what went and what came.
        Paths, each lesson as id | title | channel | length | age | views:
    """.trimIndent()

    /** Modes, apart from [PATCH] for the same reason as [FEED]. */
    val MODES: String = """
        A mode is for "after 11pm", "on weekday mornings", "on mobile data": while "when" holds, the app is different,
        then it goes back by itself. Never use set_theme or remove for such a request; those are permanent.
        - set_mode {"mode":{"id":"night","name":"Night","when":{"from":"23:00","to":"06:00"},
          "theme":{"mode":"dark"},"settings":{"autoplayNext":false}}}  adds the mode or replaces the one with its id.
        - when (all given must hold): from and to together, local 24-hour HH:mm, may cross midnight; days
          ["mon","tue",...]; network wifi|mobile; screen on|off. "After 11pm" with no end: say which end you chose.
        - It may change: theme (fields of set_theme), "show":["<id>"] (sections or components on screen only while a
          mode shows them), "hide":["<id>"], settings {"autoplayNext":true|false}. Nothing else.
        - Short videos in the morning, long in the evening: insert one list for each, then one mode that shows each.
          Every screen must keep something when no mode holds.
        - The theme changes at the minute; sections change when the screen is next opened or refreshed.
        - remove_mode {"id"}; "enabled":false turns one off. Settings lists them with a switch.
    """.trimIndent()

    private fun defs(catalog: CapabilityCatalog): JsonObject =
        JsonSchemaGenerator.patchSchema(catalog).getValue("\$defs").jsonObject

    private fun param(param: ParamCapability): String {
        val optional = if (param.required) "" else "?"
        val values = if (param.values.isNotEmpty()) " ${param.values.joinToString("|")}" else ""
        val range = if (param.min != null && param.max != null) " ${param.min}-${param.max}" else ""
        return "${param.name}$optional$values$range"
    }

    /** A prop's type in a few characters: an enum's values, a range, or the JSON type. */
    private fun type(schema: JsonObject?): String {
        if (schema == null) return ""
        (schema["enum"] as? JsonArray)?.let { values ->
            return values.joinToString("|") { (it as? JsonPrimitive)?.content.orEmpty() }
        }
        val type = schema.text("type") ?: if (schema["\$ref"] != null) "object" else "value"
        val min = (schema["minimum"] as? JsonPrimitive)?.content
        val max = (schema["maximum"] as? JsonPrimitive)?.content
        return when {
            type == "integer" && min != null && max != null -> "$min-$max"
            type == "boolean" -> "bool"
            type == "string" -> "text"
            else -> type
        }
    }

    private fun firstSentence(text: String): String {
        val end = text.indexOf(". ")
        return if (end < 0) text.trim() else text.substring(0, end + 1).trim()
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private const val COMPONENT_PREFIX = "Component_"
}
