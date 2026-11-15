package com.morphix.agent

import kotlinx.coroutines.CancellationException

/** How one request ended. */
sealed interface AgentOutcome {
    /** A validated change waiting for the user's Apply or Discard. */
    data class Proposed(val proposal: Proposal, val note: String?) : AgentOutcome

    /** A plain answer: a question back, an explanation, or "that is not possible here". */
    data class Reply(val text: String) : AgentOutcome

    data class Failed(val reason: String) : AgentOutcome
}

/** One tool call, kept so the UI can show what the agent looked at. */
data class AgentStep(val tool: String, val ok: Boolean)

data class AgentResult(
    val outcome: AgentOutcome,
    val steps: List<AgentStep>,
    /** The conversation after this request, without the system prompt; pass it back as history. */
    val conversation: List<ChatMessage>,
)

/**
 * The agent loop (plan §5). The model reads through tools, proposes one patch, and stops: a
 * proposal ends the turn so the user decides. Validation errors go back to the model as tool
 * results, and the loop is capped so a confused model cannot spin.
 */
class Agent(
    private val model: ChatModel,
    private val tools: AgentTools,
    private val maxIterations: Int = 8,
    private val systemPrompt: String = SYSTEM_PROMPT,
) {
    suspend fun run(request: String, history: List<ChatMessage> = emptyList()): AgentResult {
        val conversation = history.toMutableList()
        conversation += ChatMessage.User(request.trim())
        val steps = mutableListOf<AgentStep>()

        repeat(maxIterations) {
            val reply = try {
                model.complete(ChatRequest(listOf(ChatMessage.System(systemPrompt)) + conversation, tools.specs))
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
                return AgentResult(AgentOutcome.Failed("The model could not be reached: ${e.message ?: e.javaClass.simpleName}"), steps, conversation)
            }
            conversation += ChatMessage.Assistant(reply.text, reply.toolCalls)
            if (reply.toolCalls.isEmpty()) {
                val text = reply.text?.trim().orEmpty()
                val outcome = if (text.isEmpty()) AgentOutcome.Failed("The model returned nothing.") else AgentOutcome.Reply(text)
                return AgentResult(outcome, steps, conversation)
            }
            var proposal: Proposal? = null
            reply.toolCalls.forEach { call ->
                val outcome = tools.execute(call)
                conversation += ChatMessage.Tool(call.id, call.name, outcome.content)
                steps += AgentStep(call.name, ok = !outcome.content.startsWith("{\"ok\":false"))
                // Only the first valid proposal in a turn counts.
                if (proposal == null) proposal = outcome.proposal
            }
            proposal?.let { return AgentResult(AgentOutcome.Proposed(it, reply.text?.trim()?.ifEmpty { null }), steps, conversation) }
        }
        return AgentResult(
            AgentOutcome.Failed("I could not work out a valid change in $maxIterations steps."),
            steps,
            conversation,
        )
    }

    companion object {
        val SYSTEM_PROMPT = """
            You customise Morphix, a YouTube client whose screens, theme and behaviour are described by
            one JSON experience definition. You change the app only by proposing patches to that
            definition with propose_changes. You cannot run code, and nothing changes until the user
            accepts your proposal.

            How to work:
            1. Read before you write. Start with get_definition(outline); read the part you will change.
            2. Use only what get_capabilities lists. If the request needs something that is not there,
               say so plainly and offer the closest thing that is possible. Do not invent components,
               props, sources, actions or events.
            3. For a new data source, call preview_query first and tell the user if it is empty.
            4. Propose the smallest patch that does what was asked, with a one-sentence summary in the
               user's words. If propose_changes returns errors, fix them using each hint and try again.
            5. If the request is ambiguous in a way that changes the result, ask one short question
               instead of guessing.
            6. If nothing should change (it is already so, it is impossible, or you need to ask), reply
               in plain text and do not call a tool. There is no tool for "no change".

            Your tools are exactly: get_definition, get_capabilities, list_user_data, preview_query,
            propose_changes. Use these names as written and always pass their arguments as JSON.

            Patch operations (the "ops" array of propose_changes). Before adding screens, nodes, data
            sources or workflows, read get_capabilities(patch) and the schema:<Name> entries you need.
            Tool results are large: read only what the request needs.
            - {"op":"set_props","id":"<nodeId>","props":{...}}          change a component's props
            - {"op":"move","id":"<nodeId>","parentId":"<containerId>","index":0}
            - {"op":"remove","id":"<nodeId>"}   {"op":"insert","parentId":"...","node":{...},"index":0}
            - {"op":"set_theme","theme":{"mode":"dark|light|system","dynamicColor":false,
               "seedColor":"#RRGGBB","cornerRadius":"none|small|medium|large"}}   only the keys to change
            - {"op":"set_content_rules","rules":{"hideShorts":true}}
            - {"op":"set_video_screen","videoScreen":{"sections":["player","info","description",
               "comments","related"],"player":{"defaultSpeed":1.5,"doubleTapSeekSec":10}}}
            - {"op":"set_navigation","navigation":{"tabs":[...],"startScreen":"<screenId>"}}
               tabs replaces the whole list, so send every tab you want to keep
            - add_screen, remove_screen, set_data_source, remove_data_source,
              upsert_collection_type, remove_collection_type, upsert_workflow, remove_workflow

            Changing the definition never deletes the user's collections, history or subscriptions.
        """.trimIndent()
    }
}
