package com.morphix.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.agent.ActionProposal
import com.morphix.agent.Agent
import com.morphix.agent.AgentOutcome
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.PatchDescriber
import com.morphix.agent.Proposal
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChangeStatus { Pending, Applied, Discarded, Failed }

/** One row of the assistant conversation as the user sees it. */
sealed interface AssistantEntry {
    val id: Int

    data class User(override val id: Int, val text: String) : AssistantEntry

    data class Reply(override val id: Int, val text: String, val isError: Boolean = false) : AssistantEntry

    /** A proposed change. Nothing is committed until [ChangeStatus.Applied]. */
    data class Change(
        override val id: Int,
        val summary: String,
        val lines: List<String>,
        val warnings: List<String>,
        val status: ChangeStatus = ChangeStatus.Pending,
        val failure: String? = null,
        /** True for changes to the user's collections: they run at once and Undo does not cover them. */
        val isData: Boolean = false,
        /** A player or download command rather than a collection edit; changes the card's wording. */
        val isPlayer: Boolean = false,
    ) : AssistantEntry
}

data class AssistantState(
    val entries: List<AssistantEntry> = emptyList(),
    val busy: Boolean = false,
    val model: ModelSettings = ModelSettings(),
    /** The profile whose capability probe is running right now. */
    val checkingProfile: String? = null,
) {
    /** Shown in the sheet: which model answers, or that it is the scripted stand-in. */
    val modelNote: String get() = model.modelNote
}

/**
 * The assistant conversation. It runs the agent loop and holds proposals; the **only** place a
 * proposal becomes a definition version is [apply], which the user triggers from the change card.
 * Applying goes through [DefinitionEngine.apply] like every other change, so it is validated
 * against the head at that moment and can be undone from the shell menu.
 */
@HiltViewModel
class AssistantViewModel @Inject constructor(
    private val core: MorphixCore,
    private val engine: DefinitionEngine,
    model: ChatModel,
    private val modelStore: ModelProfileStore,
    private val prober: CapabilityProber,
) : ViewModel() {
    private val agent = Agent(model, AgentTools(core, { engine.current }))
    private var conversation: List<ChatMessage> = emptyList()
    private val proposals = mutableMapOf<Int, Pair<Proposal, String>>()
    private val dataProposals = mutableMapOf<Int, ActionProposal>()
    private var nextId = 0

    private val _state = MutableStateFlow(AssistantState(model = modelStore.settings.value))
    val state: StateFlow<AssistantState> = _state

    init {
        viewModelScope.launch {
            modelStore.settings.collect { settings -> _state.update { it.copy(model = settings) } }
        }
    }

    /**
     * Adds ([id] null) or updates a profile and makes a new one active. A new model starts a new
     * conversation, then its capabilities are measured. [apiKey] null keeps the stored key.
     */
    fun saveProfile(id: String?, name: String, baseUrl: String, model: String, apiKey: String?) {
        val profileId = modelStore.saveProfile(id, name, baseUrl, model, apiKey)
        clear()
        probe(profileId)
    }

    /** Switches the assistant to a saved profile, or back to the scripted stand-in with null. */
    fun selectProfile(id: String?) {
        modelStore.select(id)
        clear()
    }

    fun removeProfile(id: String) {
        val wasActive = modelStore.settings.value.activeId == id
        modelStore.remove(id)
        if (wasActive) clear()
    }

    fun useScriptedModel() {
        selectProfile(null)
    }

    /** Runs the capability probe for one profile and stores its result. */
    fun probe(id: String) {
        val profile = modelStore.profile(id) ?: return
        _state.update { it.copy(checkingProfile = id) }
        viewModelScope.launch {
            val report = prober.probe(profile)
            modelStore.setProbe(id, report)
            _state.update { it.copy(checkingProfile = null) }
        }
    }

    fun send(text: String) {
        val request = text.trim()
        if (request.isEmpty() || _state.value.busy) return
        add(AssistantEntry.User(nextId++, request))
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = agent.run(request, conversation)
            conversation = result.conversation.takeLast(MAX_HISTORY)
            when (val outcome = result.outcome) {
                is AgentOutcome.Reply -> add(AssistantEntry.Reply(nextId++, outcome.text))

                is AgentOutcome.Failed -> add(AssistantEntry.Reply(nextId++, outcome.reason, isError = true))

                is AgentOutcome.Proposed -> {
                    outcome.note?.let { add(AssistantEntry.Reply(nextId++, it)) }
                    val id = nextId++
                    proposals[id] = outcome.proposal to request
                    add(
                        AssistantEntry.Change(
                            id = id,
                            summary = outcome.proposal.summary,
                            lines = PatchDescriber.describe(outcome.proposal.patch),
                            warnings = outcome.proposal.warnings.map { it.message },
                        ),
                    )
                }

                is AgentOutcome.ProposedActions -> {
                    outcome.note?.let { add(AssistantEntry.Reply(nextId++, it)) }
                    val id = nextId++
                    dataProposals[id] = outcome.proposal
                    add(
                        AssistantEntry.Change(
                            id = id,
                            summary = outcome.proposal.summary,
                            lines = outcome.proposal.lines,
                            warnings = outcome.proposal.warnings,
                            isData = true,
                            isPlayer = outcome.proposal.actions.all { it.isPlaybackAction() },
                        ),
                    )
                }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun apply(id: Int) {
        if (status(id) != ChangeStatus.Pending) return
        dataProposals.remove(id)?.let { return perform(id, it) }
        val (proposal, request) = proposals[id] ?: return
        viewModelScope.launch {
            when (val result = engine.apply(proposal.patch, VersionSource.Agent, proposal.summary, request)) {
                is ApplyResult.Committed -> setStatus(id, ChangeStatus.Applied)

                // The definition changed since the proposal was made and the patch no longer fits.
                is ApplyResult.Rejected -> setStatus(id, ChangeStatus.Failed, result.errors.firstOrNull()?.message)
            }
            proposals.remove(id)
        }
    }

    /**
     * Runs confirmed data actions in order and stops at the first one the kernel rejects. Earlier
     * actions stay done, so the failure message says how far it got.
     */
    private fun perform(id: Int, proposal: ActionProposal) {
        viewModelScope.launch {
            proposal.actions.forEachIndexed { index, action ->
                val result = core.perform(action)
                if (result is ActionResult.Rejected) {
                    val done = if (index == 0) "Nothing was changed." else "The first $index of ${proposal.actions.size} steps were done."
                    setStatus(id, ChangeStatus.Failed, "${proposal.lines.getOrNull(index) ?: "A step"} failed: ${result.message}. $done")
                    return@launch
                }
            }
            setStatus(id, ChangeStatus.Applied)
        }
    }

    fun discard(id: Int) {
        if (status(id) != ChangeStatus.Pending) return
        proposals.remove(id)
        dataProposals.remove(id)
        setStatus(id, ChangeStatus.Discarded)
    }

    fun clear() {
        if (_state.value.busy) return
        conversation = emptyList()
        proposals.clear()
        dataProposals.clear()
        _state.update { it.copy(entries = emptyList()) }
    }

    private fun status(id: Int) = (_state.value.entries.firstOrNull { it.id == id } as? AssistantEntry.Change)?.status

    private fun setStatus(id: Int, status: ChangeStatus, failure: String? = null) = _state.update { state ->
        state.copy(
            entries = state.entries.map { entry ->
                if (entry is AssistantEntry.Change && entry.id == id) entry.copy(status = status, failure = failure) else entry
            },
        )
    }

    private fun add(entry: AssistantEntry) = _state.update { it.copy(entries = it.entries + entry) }

    private companion object {
        /** Enough for follow-ups; resumable, persisted conversations are P7. */
        const val MAX_HISTORY = 40
    }
}

/** Player controls and downloads use the same confirmation path as collection changes. */
private fun com.morphix.core.api.Action.isPlaybackAction(): Boolean = when (this) {
    is com.morphix.core.api.Action.PlayerSleep,
    com.morphix.core.api.Action.PlayerSleepEndOfItem,
    com.morphix.core.api.Action.PlayerCancelSleep,
    is com.morphix.core.api.Action.PlayerAudioOnly,
    is com.morphix.core.api.Action.DownloadSave,
    is com.morphix.core.api.Action.DownloadRemove,
    is com.morphix.core.api.Action.SettingsSet -> true

    else -> false
}
