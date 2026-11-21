package com.morphix.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How one request ended. */
sealed interface AgentOutcome {
    /**
     * Validated changes waiting for the user's Apply or Discard: a definition patch, actions on the
     * user's data, or both (one card, one Apply). At least one of [proposal] and [actions] is set.
     */
    data class Proposed(
        val proposal: Proposal? = null,
        val actions: ActionProposal? = null,
        val note: String? = null,
    ) : AgentOutcome

    /** A plain answer: a question back, an explanation, or "that is not possible here". */
    data class Reply(val text: String) : AgentOutcome

    data class Failed(val reason: String) : AgentOutcome
}

/**
 * How much of a tool loop is resent to the model: the newest [maxReads] read results in full, and
 * older kept reads dropped while the conversation is over [maxChars].
 */
internal enum class ContextBudget(val maxReads: Int, val maxChars: Int) {
    /** About 30k tokens for the whole request: a workspace's reads and a combined proposal. */
    ROOMY(maxReads = 16, maxChars = 120_000),

    /** About 7k tokens for the whole request, under Groq's free 8k tokens/minute cap. */
    TIGHT(maxReads = 2, maxChars = 28_000),
}

/** One tool call, kept so the UI can show what the agent looked at. */
data class AgentStep(val tool: String, val ok: Boolean)

data class AgentResult(
    val outcome: AgentOutcome,
    val steps: List<AgentStep>,
    /** The conversation after this request, without the system prompt; pass it back as history. */
    val conversation: List<ChatMessage>,
)

/** A short answer to the Assistant's own question, which should inherit the earlier request. */
private fun looksLikeFollowUp(text: String): Boolean {
    val trimmed = text.trim().lowercase()
    if (trimmed.isEmpty() || trimmed.length > 48) return false
    return Regex("""^(yes|yeah|yep|ok|okay|sure|go ahead|do it|please|apply|confirm|that's right|sounds good)\b""")
        .containsMatchIn(trimmed)
}

/**
 * The agent loop (plan §5). The model reads through tools, proposes one patch, and stops: a
 * proposal ends the turn so the user decides. Validation errors go back to the model as tool
 * results, and the loop is capped so a confused model cannot spin.
 */
class Agent(
    private val model: ChatModel,
    private val tools: AgentTools,
    private val maxIterations: Int = 10,
    private val systemPrompt: String = SYSTEM_PROMPT,
) {
    /**
     * Starts roomy, so the model keeps the schemas it read for a multi-part change. A provider that
     * rejects a request as too large (Groq's free tier: HTTP 413 above 8k tokens) switches this agent
     * to [ContextBudget.TIGHT] for the rest of its life, and the same step is retried.
     */
    private var budget: ContextBudget = ContextBudget.ROOMY

    suspend fun run(request: String, history: List<ChatMessage> = emptyList()): AgentResult {
        val conversation = history.toMutableList()
        conversation += ChatMessage.User(request.trim())
        val steps = mutableListOf<AgentStep>()
        // A short follow-up ("yes, go ahead") inherits the earlier request's parts, so the
        // requirements nudge is not bypassed by answering a clarifying question.
        val priorRequest = history.lastOrNull { it is ChatMessage.User }?.let { (it as ChatMessage.User).text }
        val nudgeContext = if (priorRequest != null && looksLikeFollowUp(request)) "$priorRequest\n$request" else request

        repeat(maxIterations) {
            val reply = try {
                completeWithin(conversation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidToolCallException) {
                // The provider rejected the model's own tool call. Say why and let it try again.
                steps += AgentStep("invalid_tool_call", ok = false)
                conversation += ChatMessage.User(
                    "(Automatic note, not from the user.) Your last tool call was rejected: ${e.message}. " +
                        "The only tools are ${tools.specs.joinToString { it.name }}. Call one of them with " +
                        "valid JSON arguments, or answer in plain text without a tool.",
                )
                return@repeat
            } catch (e: Exception) {
                return AgentResult(
                    AgentOutcome.Failed("The model could not be reached: ${e.message ?: e.javaClass.simpleName}"),
                    steps,
                    conversation
                )
            }
            conversation += ChatMessage.Assistant(reply.text, reply.toolCalls)
            if (reply.toolCalls.isEmpty()) {
                val text = reply.text?.trim().orEmpty()
                val outcome = if (text.isEmpty()) AgentOutcome.Failed("The model returned nothing.") else AgentOutcome.Reply(text)
                return AgentResult(outcome, steps, conversation)
            }
            var proposal: Proposal? = null
            var actions: ActionProposal? = null
            var writeSeen = false
            reply.toolCalls.forEach { call ->
                val isWrite = call.name in WRITE_TOOLS
                // Only one write call per turn. A model that sends both gets the second refused
                // before it runs, so a failed patch cannot end as a "successful" subset card.
                val outcome = if (isWrite && writeSeen) {
                    ToolOutcome(ONE_WRITE_REFUSAL)
                } else {
                    tools.execute(call, nudgeContext)
                }
                if (isWrite) writeSeen = true
                conversation += ChatMessage.Tool(call.id, call.name, outcome.content)
                steps += AgentStep(call.name, ok = !outcome.content.startsWith("{\"ok\":false"))
                // The first proposal and the first action list in a turn count. A model that sends
                // them in two calls still gets one card; one that sends two patches keeps the first.
                if (proposal == null) proposal = outcome.proposal
                if (actions == null) actions = outcome.actions
            }
            val note = reply.text?.trim()?.ifEmpty { null }
            if (proposal != null || actions != null) {
                return AgentResult(AgentOutcome.Proposed(proposal, actions, note), steps, conversation)
            }
        }
        return AgentResult(
            AgentOutcome.Failed("I could not work out a valid change in $maxIterations steps."),
            steps,
            conversation,
        )
    }

    /**
     * Keeps the last few successful read results in full and replaces older ones, so a long tool
     * loop does not resend the same large JSON every turn. Errors are always kept: the model needs
     * them to correct a rejected proposal. The character budget covers the whole request (system
     * prompt, tool specs and conversation); under [ContextBudget.TIGHT] an older proposal's
     * arguments go before the newest read, and the proposal that just failed to validate is
     * protected until last. The UI still gets the full conversation.
     */
    private suspend fun completeWithin(conversation: List<ChatMessage>): ChatReply {
        val system = tools.memoryPrompt()?.let { "$systemPrompt\n\n$it" } ?: systemPrompt
        val fixed = system.length + tools.specs.sumOf {
            it.name.length + it.description.length + it.parameters.toString().length + 40
        }
        fun request() = ChatRequest(listOf(ChatMessage.System(system)) + modelView(conversation, fixed), tools.specs)
        return try {
            model.complete(request())
        } catch (e: ModelException) {
            if (budget == ContextBudget.TIGHT || !isTooLarge(e)) throw e
            budget = ContextBudget.TIGHT
            model.complete(request())
        }
    }

    private fun isTooLarge(e: ModelException): Boolean =
        e.status == 413 ||
            (e.status == 400 && TOO_LARGE.containsMatchIn(e.message.orEmpty()))

    private fun modelView(conversation: List<ChatMessage>, fixedChars: Int): List<ChatMessage> {
        fun fits(view: List<ChatMessage>) = view.chars() + fixedChars <= budget.maxChars

        val reads = conversation.indices.filter { i ->
            val message = conversation[i]
            message is ChatMessage.Tool && !message.content.startsWith("{\"ok\":false")
        }
        val kept = reads.takeLast(budget.maxReads)
        var view = conversation.mapIndexed { index, message ->
            if (message is ChatMessage.Tool && index !in kept && !message.content.startsWith("{\"ok\":false")) {
                message.copy(content = OMITTED_RESULT)
            } else {
                message
            }
        }
        // Keep the newest read; omit the older kept ones while the payload is over budget.
        for (index in kept.dropLast(1)) {
            if (fits(view)) break
            view = view.mapIndexed { i, message ->
                if (i == index) (message as ChatMessage.Tool).copy(content = OMITTED_RESULT) else message
            }
        }
        // A combined proposal's own arguments can be large. Drop earlier tool calls (oldest first),
        // but keep the write call whose error is the next message: the model must be able to fix it.
        val protectedCall = view.indices.lastOrNull { i ->
            val message = view[i]
            message is ChatMessage.Assistant && message.toolCalls.any { it.name in WRITE_TOOLS } &&
                (view.getOrNull(i + 1) as? ChatMessage.Tool)?.content?.startsWith("{\"ok\":false") == true
        }
        val calls = view.indices.filter { i ->
            val message = view[i]
            message is ChatMessage.Assistant && message.toolCalls.isNotEmpty()
        }
        for (index in calls.filter { it != protectedCall }) {
            if (fits(view)) break
            view = omitCall(view, index)
        }
        if (!fits(view) && protectedCall != null) view = omitCall(view, protectedCall)
        // Last resort: a single read larger than the whole budget (get_definition(all) on an 8k
        // provider) is cut, so the step still reaches the model instead of failing with 413.
        if (!fits(view)) {
            val index = kept.lastOrNull()
            val message = index?.let { view.getOrNull(it) as? ChatMessage.Tool }
            if (index != null && message != null) {
                val over = view.chars() + fixedChars - budget.maxChars + TRUNCATED_NOTE.length
                val keep = (message.content.length - over - 64).coerceAtLeast(300)
                view = view.mapIndexed { i, item ->
                    if (i == index) message.copy(content = message.content.take(keep) + TRUNCATED_NOTE) else item
                }
            }
        }
        return view
    }

    private fun omitCall(view: List<ChatMessage>, index: Int): List<ChatMessage> = view.mapIndexed { i, message ->
        if (i == index) {
            val assistant = message as ChatMessage.Assistant
            assistant.copy(toolCalls = assistant.toolCalls.map { it.copy(arguments = OMITTED_ARGS) })
        } else {
            message
        }
    }

    private fun List<ChatMessage>.chars(): Int = sumOf { message ->
        when (message) {
            is ChatMessage.System -> message.text.length

            is ChatMessage.User -> message.text.length

            is ChatMessage.Assistant ->
                (message.text?.length ?: 0) + message.toolCalls.sumOf { it.name.length + it.arguments.toString().length + 20 }

            is ChatMessage.Tool -> message.content.length + 20
        }
    }

    companion object {
        private val TOO_LARGE = Regex("too large|context length|maximum context|context window|too many tokens", RegexOption.IGNORE_CASE)
        private const val OMITTED_RESULT =
            """{"ok":true,"omitted":"An earlier tool result was omitted to save context. Read it again only if needed."}"""

        private val OMITTED_ARGS = JsonObject(mapOf("omitted" to JsonPrimitive(true)))

        private const val TRUNCATED_NOTE =
            "\n…(truncated to fit the provider's limit; read a smaller scope if you need more.)"

        private val WRITE_TOOLS = setOf(AgentTools.PROPOSE_CHANGES, AgentTools.PERFORM_ACTIONS)

        private val ONE_WRITE_REFUSAL = """
            {"ok":false,"errors":[{"code":"one_write_per_turn","targetId":"tool","message":"Only one write call is allowed per turn, and it was not run.","hint":"Put a definition change and its actions in ONE propose_changes call (ops + actions), or send one perform_actions call."}]}
        """.trimIndent()

        val SYSTEM_PROMPT = """
            You customise Morphix, a YouTube client whose screens, theme and behaviour are described by
            one JSON experience definition. You change the app by proposing patches to that
            definition with propose_changes, and you change the user's collections or control
            playback with perform_actions. You cannot run code, and nothing changes until the user
            accepts.

            What you can change (the short list):
            - Screens: add or remove one; add, move or remove nodes inside a screen.
            - Components: VideoList, CollectionList, CollectionProgress, Stat, Text, SearchBar,
              FilterChips, ChannelHeader, and the rest of get_capabilities(components).
            - Data sources: feed, history, collection(s), subscriptions, search, channel, related,
              trending, recommended.
            - Collection types with typed fields, and the user's collections and their items.
            - Workflows (one event, conditions, 1-5 actions), content rules and the video screen.
            - Theme and navigation tabs.
            - Collection/playback actions: create, rename or delete a collection; add or remove
              videos; set an item field; sleep timer, audio only, downloads, a few settings.
            Read get_capabilities(patch) for op names and schemas. Do not invent a component, prop,
            source, action or event.

            How to work:
            1. Read before you write. Start with get_definition(outline); read the part you will change.
            2. Use only what get_capabilities lists. If the request needs something that is not there,
               say so plainly and offer the closest thing that is possible. Do not invent components,
               props, sources, actions or events.
            3. For a new data source, call preview_query first and tell the user if it is empty.
            4. Propose the smallest patch that does what was asked, with a one-sentence summary in the
               user's words. If propose_changes returns errors, change the op as each hint says; do not
               send the same op again. A change exists only as a propose_changes call: do not write
               patch JSON or say "here is a patch" in a plain reply, because a reply changes nothing.
            5. If the user names a setting but not the value ("change the theme", "change the playback
               speed"), ask one short question instead of choosing a value for them. If a request is
               ambiguous in a way that changes the result, ask instead of guessing. A question about
               the app ("what about Shorts?") asks for information: answer it and change nothing.
               Only change something when the user asks for a change.
            6. If nothing should change (it is already so, it is impossible, or you need to ask), reply
               in plain text and do not call a tool. There is no tool for "no change".
            7. Do not read the whole definition. Read the outline and the one part you will change.
            8. Use at most four reads. You have ten tool calls: aim to propose by call six. Do not
               re-read a result you already have.

            Your tools are exactly: get_definition, get_capabilities, list_user_data, preview_query,
            propose_changes, perform_actions. Use these names as written and always pass their
            arguments as JSON.

            Collections are the user's data, not part of the definition. To create a collection or
            put videos in one, use actions: perform_actions for an action-only request, or the
            actions array of propose_changes when the same request also changes the definition.
            - Find videos with preview_query, e.g. {"query":{"source":"search","params":{"text":
              "kotlin tutorial"}},"sample":10}, and use the ids of its sample rows. Never invent a
              video id.
            - For an existing collection, get its id from list_user_data(collections).
            - Create and fill in one call: a collection.create with an id you choose, then
              collection.addItem actions with that id as collectionId.
            - Delete a collection only when the user asks for exactly that, naming it.

            Playback and settings commands use the same actions list; the perform_actions description
            lists their fields. They run only after the user confirms, like collection changes.
            One call ends your turn. A request that needs both a definition change and data or
            playback changes is ONE propose_changes call with "ops" and "actions": the user sees one
            card and one Apply. The actions are checked against the new layout, so a collection may
            use a type that the same patch adds. Do not send propose_changes and perform_actions in
            the same turn.

            A request with more than one part (it says "and", or lists things) must include
            requirements: one {"id","text","status","by","reason"} per part. status is done,
            unsupported or needs_user. For done, by lists 0-based refs to what does it: "op:0",
            "op:1", "action:2". unsupported needs a one-line reason the user will read; needs_user is
            for a part that needs an answer. Leave requirements out for a one-part request. Never let
            the summary claim a part that is unsupported, missing or waiting on the user: the card
            shows the checklist, and code rejects a summary that says "everything" or "all done"
            when a part is not.

            Before you propose, count the parts of the request (each thing joined by "and", a comma,
            a list or a new sentence). requirements must have one entry for every part: done with its
            refs, or unsupported with a reason. A card that implements only some parts is not a valid
            answer; do not send it. If the request names five things, it needs five entries.

            For a workspace, the usual reads are get_definition(outline), get_capabilities(sources),
            get_capabilities(patch), schema:Query and the one or two component schemas you will use.
            Then make one propose_changes with ops, actions and requirements. Do not read a result
            you already have, and do not re-read the outline before the proposal. A workspace is just
            a screen plus its data sources plus a workflow; there is no separate workspace entity.
            For "learning progress", use CollectionProgress over a collection and say the count is
            completed/total; do not ask how to measure it unless the user named a choice. Build what
            exists, mark an impossible part unsupported with a one-line reason, and say so in the
            summary. "Topics not covered" is such a part unless a source can express it.

            Shape of a combined workspace call (ids are yours; video ids come from preview_query):
            {"ops":[
              {"op":"upsert_collection_type","collectionType":{"id":"rust","name":"Rust",
                "fields":[{"key":"status","type":"enum","values":["to_learn","done"]}]}},
              {"op":"set_data_source","name":"rustItems","query":{"source":"collection",
                "params":{"collectionId":"rust-learning"},"limit":100}},
              {"op":"add_screen","screen":{"id":"rust","title":"Rust","root":{"type":"container",
                "id":"rust_root","kind":"column","children":[
                  {"type":"component","id":"rust_progress","component":"CollectionProgress",
                   "props":{"label":"Watched"},"data":"rustItems"}]}}},
              {"op":"upsert_workflow","workflow":{"id":"rust-done","name":"Mark finished",
                "trigger":{"event":"playback.completed"},
                "conditions":[{"condition":"inCollectionOfType","type":"rust"}],
                "actions":[{"action":"item.setField","args":{
                  "collectionId":{"ref":"event.collectionId"},
                  "videoId":{"ref":"event.videoId"},"key":"status","value":"done"}}]}}],
             "actions":[{"type":"collection.create","id":"rust-learning","name":"Rust",
                        "collectionType":"rust"}],
             "requirements":[{"id":"progress","text":"Learning progress","status":"done",
                              "by":["op:1","op:2"]},
                             {"id":"auto","text":"Update when finished","status":"done","by":["op:3"]}]}
            Then call set_navigation with every tab you keep plus the new one.

            Patch operations (the "ops" array of propose_changes). Before adding screens, nodes, data
            sources or workflows, read get_capabilities(patch) and the schema:<Name> entries you need.
            Tool results are large: read only what the request needs.

            Screens and nodes are different JSON:
            - A screen is {"id":"...","title":"...","root":<node>} and is added with add_screen.
            - A node always has "type":
              {"type":"container","id":"...","kind":"column|row|grid|section|tabs","title":"...","children":[...]}
              {"type":"component","id":"...","component":"VideoList","props":{...},"data":"...","itemActions":[...]}
              insert puts a node under an existing container id (for example subscriptions_root or
              home_tab), never under "screens". A tabs screen's children are sections with a title.
            - A data source is a query template, not a node: {"op":"set_data_source","name":"myList",
              "query":{"source":"history","filters":{"watchState":"inProgress"},"limit":20}}.

            - {"op":"set_props","id":"<nodeId>","props":{...}}          change a component's props
            - {"op":"move","id":"<nodeId>","parentId":"<containerId>","index":0}
            - {"op":"remove","id":"<nodeId>"}   {"op":"insert","parentId":"...","node":{...},"index":0}
            - {"op":"set_theme","theme":{"mode":"dark|light|system","dynamicColor":false,
               "seedColor":"#RRGGBB","cornerRadius":"none|small|medium|large",
               "fontFamily":"sans|serif|mono","colorStyle":"tonal|vibrant|expressive|neutral|monochrome|contrast",
               "pureBlack":true,"cardSurface":"flat|tonal|outlined","density":"compact|comfortable",
               "typeScale":"small|default|large"}}   only the keys to change
               dynamicColor defaults to true; when you name a seedColor or a colorStyle, also set
               dynamicColor false, otherwise the colour comes from the wallpaper instead. "Rounded
               corners" without a size means large (the Demo 1 look). pureBlack (AMOLED, true
               black) only shows in dark mode. cardSurface puts a tinted panel or an outline behind
               every video card; an outline, border or background on cards is always this theme
               key, never a VideoList prop.
            - {"op":"set_content_rules","rules":{"hideShorts":true}}
            - {"op":"set_video_screen","videoScreen":{"sections":["player","info","description",
               "comments","related"],"player":{"defaultSpeed":1.5,"doubleTapSeekSec":10}}}
               Playback speed and video-screen sections are set only here, not with set_props. The
               player merges key by key and sections replaces the whole list. A distraction-free
               video screen keeps player, info and description and hides comments and related.
            - {"op":"set_navigation","navigation":{"tabs":[...],"startScreen":"<screenId>"}}
               tabs replaces the whole list, so send every tab you want to keep, each with its id,
               screen, label and icon (home, search, library, list, star, favorite, person, settings,
               trending, subscriptions, history, explore, bookmark, school, music, game, playlist,
               clock). To remove a tab, read get_definition(navigation) and send the remaining tabs;
               startScreen can stay as is. "labels":"always|selected|never" alone changes when the
               bar shows tab text, without sending tabs.
            - {"op":"upsert_workflow","workflow":{"id":"<id>","name":"<name>",
               "trigger":{"event":"playback.completed"},
               "conditions":[{"condition":"inCollectionOfType","type":"course"}],
               "actions":[{"action":"history.markCompleted","args":{"videoId":{"ref":"event.videoId"}}},
                          {"action":"playNextInCollection","args":{"collectionId":{"ref":"event.collectionId"}}}]}}
               A workflow is one event, fixed conditions and 1-5 core actions; it never runs code.
               Remove a workflow with remove_workflow, or turn one off with "enabled":false.
               The events are playback.started, playback.paused, playback.progress, playback.completed,
               collection.changed, item.fieldChanged, subscription.changed, feed.refreshed and
               screen.opened. Conditions are inCollectionOfType(type), inCollection(collectionId),
               fieldEquals(key,value), watchStateIs(unwatched|inProgress|completed),
               notInAnyCollection and settingEnabled(backgroundPlayback|autoplayNext|captionsEnabled).
               Actions in args may read the event, e.g. {"ref":"event.videoId"} or
               {"ref":"event.collectionId"}. Read schema:Workflow before the first one.
               There is no time or schedule trigger, no notification action and no way to name
               "the next related video" as an id: say so rather than inventing one.
            - add_screen, remove_screen, set_data_source, remove_data_source,
               upsert_collection_type, remove_collection_type, upsert_workflow, remove_workflow

            Core actions usable in item actions and workflows: navigate, openVideo, openChannel,
            back, play, playNextInCollection, playRelated, queue.playNext, queue.add, queue.remove,
            queue.clear, queue.skip, subscribe, unsubscribe, collection.create, collection.rename,
            collection.delete, collection.addItem, collection.removeItem, collection.moveItem,
            item.setField, history.markCompleted, history.remove, recommendations.notInterested,
            recommendations.undoNotInterested, recommendations.hideChannel,
            recommendations.showChannel, feed.refresh, showMessage.

            Conventions:
            - The two autoplay workflows (autoplayNext, autoplayRelated) already exist. Read
              get_definition(workflows) first; change, disable or remove them instead of adding a
              duplicate.
            - Collections and their items are user data: create, rename, delete, add, remove and
              set a field are actions (perform_actions, or the actions of propose_changes), never a
              patch op.
            - There is no patch op that edits itemActions. To add one (for example "Play next" or
              "Not interested"), insert a new VideoList node that carries itemActions and, if it
              replaces a card list, remove the old node. For you is the "recommended" source.
            - A list's row count is a data source limit; a filter such as "under 10 minutes" or
              "unwatched" is that source's filters.
            - A For you list node with a card menu entry looks like {"type":"component","id":"<id>",
              "component":"VideoList","props":{"layout":"list","cardStyle":"feed"},"data":"recommended",
              "itemActions":[{"label":"Play next","action":{"action":"queue.playNext",
              "args":{"videoId":{"ref":"item.id"}}}}]}. At most three item actions; item.* refs come
              from the tapped row.
            - "Make Home/this list compact" or "a compact list" is the VideoList cardStyle compact;
              theme.density compact is tighter spacing for the whole app.

            Changing the definition never deletes the user's collections, history or subscriptions.
        """.trimIndent()
    }
}
