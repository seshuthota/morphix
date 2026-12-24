package com.morphix.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What the user did with the changes a conversation proposed. A result says "applied only if they
 * accept" and the card is tapped later, so without this a model called an applied change "still
 * only a proposal".
 */
object ProposalOutcomes {
    internal const val SHOWN = "Shown to the user"

    /**
     * The conversation with each shown proposal's result saying what became of it. [outcomes] are
     * those of all proposals, oldest first; the conversation may have lost its oldest ones.
     */
    fun told(conversation: List<ChatMessage>, outcomes: List<String>): List<ChatMessage> {
        val shown = conversation.indices.filter { conversation[it].shownProposal() != null }
        val byIndex = shown.asReversed().zip(outcomes.asReversed()).toMap()
        return conversation.mapIndexed { index, message ->
            val outcome = byIndex[index] ?: return@mapIndexed message
            val result = message.shownProposal() ?: return@mapIndexed message
            (message as ChatMessage.Tool).copy(content = JsonObject(result + ("since" to JsonPrimitive(outcome))).toString())
        }
    }

    private fun ChatMessage.shownProposal(): JsonObject? {
        if (this !is ChatMessage.Tool || name != AgentTools.PROPOSE_CHANGES) return null
        val result = runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull() ?: return null
        return result.takeIf { (it["status"] as? JsonPrimitive)?.contentOrNull?.startsWith(SHOWN) == true }
    }
}
