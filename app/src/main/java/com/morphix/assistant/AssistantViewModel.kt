package com.morphix.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.agent.Agent
import com.morphix.agent.AgentOutcome
import com.morphix.agent.AgentResult
import com.morphix.agent.AgentTools
import com.morphix.agent.ChatMessage
import com.morphix.agent.ChatModel
import com.morphix.agent.PatchDescriber
import com.morphix.agent.PathRequests
import com.morphix.agent.ProposalOutcomes
import com.morphix.agent.TimedVideo
import com.morphix.agent.VideoReader
import com.morphix.core.api.Action
import com.morphix.core.api.ActionResult
import com.morphix.core.api.MorphixCore
import com.morphix.core.api.Row
import com.morphix.layouts.SavedLayoutStore
import com.morphix.layouts.StoredLayoutShelf
import com.morphix.runtime.definition.DecodeResult
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import com.morphix.runtime.engine.UndoResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChangeStatus { Pending, Applying, Applied, Discarded, Failed, Undone }

/** One row of the assistant conversation as the user sees it. */
sealed interface AssistantEntry {
    val id: Int

    companion object {
        /** [Reply.queued] while the videos are being added. */
        const val QUEUING = "Adding…"
    }

    data class User(override val id: Int, val text: String) : AssistantEntry

    data class Reply(
        override val id: Int,
        val text: String,
        val isError: Boolean = false,
        /** A saved layout this reply offers to preview. */
        val layoutId: String? = null,
        /** Videos to play or queue from this reply. */
        val videos: List<Row.Video> = emptyList(),
        /** What "Add to queue" did; null until it is tapped. */
        val queued: String? = null,
        /** The video this answers about: times in [text] open it there. */
        val about: TimedVideo? = null,
    ) : AssistantEntry

    /** A note the Assistant kept; [forgotten] once the user deletes it. */
    data class Remembered(override val id: Int, val noteId: String, val text: String, val forgotten: Boolean = false) : AssistantEntry

    /** A proposed change. Nothing is committed until [ChangeStatus.Applied]. */
    data class Change(
        override val id: Int,
        val summary: String,
        val lines: List<String>,
        val warnings: List<String>,
        val status: ChangeStatus = ChangeStatus.Pending,
        val failure: String? = null,
        /** True when the change runs actions on the user's data; Undo does not cover them. */
        val isData: Boolean = false,
        /** A player or download command rather than a collection edit; changes the card's wording. */
        val isPlayer: Boolean = false,
        /** True when the change also commits a definition version. */
        val isDefinition: Boolean = true,
        /** What each confirmed action did, once a combined change has run. */
        val steps: List<StepResult> = emptyList(),
        /** The parts of the request and where each is handled; empty for a one-part request. */
        val requirements: List<com.morphix.agent.Requirement> = emptyList(),
        /** True once the definition version is committed, even if a later action failed. */
        val layoutApplied: Boolean = false,
        /** The version this change made; null when it made none. Undo is offered while it is the latest. */
        val versionId: String? = null,
    ) : AssistantEntry
}

data class AssistantState(
    val entries: List<AssistantEntry> = emptyList(),
    val busy: Boolean = false,
    val model: ModelSettings = ModelSettings(),
    /** The profile whose capability probe is running right now. */
    val checkingProfile: String? = null,
    /** Everything the Assistant remembers about the user; each note can be deleted. */
    val memory: List<com.morphix.agent.MemoryNote> = emptyList(),
    /** The latest saved layout version. */
    val headId: String? = null,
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
    private val sessionStore: AssistantSessionStore,
    private val memory: MemoryNoteStore,
    layouts: SavedLayoutStore,
    videos: VideoReader,
) : ViewModel() {
    private val agent = Agent(
        model,
        AgentTools(core, { engine.current }, memory = memory, layouts = StoredLayoutShelf(layouts) { engine.current }, videos = videos),
    )
    private var conversation: List<ChatMessage> = emptyList()

    /** Layout changes waiting for Apply, kept as patch JSON so they survive a restart. */
    private val proposals = mutableMapOf<Int, PendingPatch>()
    private val dataProposals = mutableMapOf<Int, PendingActions>()
    private var nextId = 0

    /** The request being answered right now; saved so a kill mid-answer is reported on restart. */
    private var inFlight: String? = null

    private val _state = MutableStateFlow(AssistantState(model = modelStore.settings.value))
    val state: StateFlow<AssistantState> = _state

    init {
        restore()
        viewModelScope.launch {
            modelStore.settings.collect { settings -> _state.update { it.copy(model = settings) } }
        }
        viewModelScope.launch {
            engine.state.collect { engineState -> _state.update { it.copy(headId = engineState.head?.id) } }
        }
        viewModelScope.launch {
            memory.notes.collect { notes ->
                val ids = notes.map { it.id }.toSet()
                _state.update { state ->
                    state.copy(
                        memory = notes,
                        entries = state.entries.map { entry ->
                            if (entry is AssistantEntry.Remembered && entry.noteId !in ids) entry.copy(forgotten = true) else entry
                        },
                    )
                }
            }
        }
    }

    /** Deletes a memory note, from the Memory list or the "Remembered" line in the chat. */
    fun forgetNote(noteId: String) {
        memory.remove(noteId)
        persist()
    }

    /** Brings back the last session: the conversation, and pending changes still to confirm. */
    private fun restore() {
        val saved = sessionStore.load() ?: return
        conversation = saved.conversation
        proposals += saved.pendingPatches
        dataProposals += saved.pendingActions
        nextId = maxOf(saved.nextId, (saved.entries.maxOfOrNull { it.id } ?: -1) + 1)
        var entries = saved.entries.map { it.toEntry() }
        // An Apply cut off by the process is offered again; its pending patch remembers how far it got.
        entries = entries.map { entry ->
            if (entry is AssistantEntry.Change && entry.status == ChangeStatus.Applying) {
                entry.copy(status = ChangeStatus.Pending)
            } else {
                entry
            }
        }
        // A change card whose proposal was not saved cannot be applied any more.
        entries = entries.map { entry ->
            if (entry is AssistantEntry.Change && entry.status == ChangeStatus.Pending &&
                entry.id !in proposals && entry.id !in dataProposals
            ) {
                entry.copy(status = ChangeStatus.Failed, failure = "This proposal was lost when the app closed. Ask again.")
            } else {
                entry
            }
        }
        if (saved.inFlight != null) {
            entries = entries + AssistantEntry.Reply(
                nextId++,
                "The app closed before I answered \"${saved.inFlight}\". Send it again if you still want it.",
                isError = true,
            )
        }
        _state.update { it.copy(entries = entries) }
        persist()
    }

    /** Saves the session after every change to it; an empty session removes the file. */
    private fun persist() {
        val entries = _state.value.entries
        if (entries.isEmpty() && conversation.isEmpty() && inFlight == null) {
            sessionStore.save(null)
            return
        }
        sessionStore.save(
            AssistantSession(
                entries = entries.map(SavedEntry::of),
                conversation = conversation,
                pendingPatches = proposals.toMap(),
                pendingActions = dataProposals.toMap(),
                nextId = nextId,
                inFlight = inFlight,
            ),
        )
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

    fun send(text: String) = text.trim().let { request -> ask(request) { history -> agent.run(request, history) } }

    /** "I didn't get it" on a lesson: asked in words like any request, answered faster because it says which lesson. */
    fun easierLesson(lesson: String, path: String) =
        ask(PathRequests.easierLesson(lesson, path)) { history -> agent.easierLesson(lesson, path, history) }

    private fun ask(request: String, answer: suspend (List<ChatMessage>) -> AgentResult) {
        if (request.isEmpty() || _state.value.busy) return
        inFlight = request
        add(AssistantEntry.User(nextId++, request))
        _state.update { it.copy(busy = true) }
        val knownNotes = memory.all().map { it.id }.toSet()
        viewModelScope.launch {
            val result = answer(ProposalOutcomes.told(conversation, changeOutcomes()))
            conversation = result.conversation.takeLast(MAX_HISTORY)
            inFlight = null
            // Say what was kept, so nothing is remembered without the user seeing it.
            memory.all().filter { it.id !in knownNotes }.forEach { note ->
                add(AssistantEntry.Remembered(nextId++, note.id, note.text))
            }
            when (val outcome = result.outcome) {
                is AgentOutcome.Reply -> add(
                    AssistantEntry.Reply(
                        nextId++,
                        outcome.text,
                        layoutId = outcome.layout?.id,
                        videos = outcome.videos,
                        about = outcome.about,
                    )
                )

                is AgentOutcome.Failed -> add(AssistantEntry.Reply(nextId++, outcome.reason, isError = true))

                is AgentOutcome.Proposed -> {
                    outcome.note?.let { add(AssistantEntry.Reply(nextId++, it)) }
                    val proposal = outcome.proposal
                    val actions = outcome.actions
                    val id = nextId++
                    val summary = proposal?.summary ?: actions?.summary.orEmpty()
                    val lines = buildList {
                        proposal?.let { addAll(PatchDescriber.describe(it.patch, base = engine.current)) }
                        actions?.let { addAll(it.lines) }
                    }
                    val warnings = buildList {
                        proposal?.warnings?.forEach { add(it.message) }
                        actions?.warnings?.let { addAll(it) }
                    }
                    val requirements = proposal?.requirements?.takeIf { it.isNotEmpty() }
                        ?: actions?.requirements.orEmpty()
                    if (proposal != null) {
                        proposals[id] = PendingPatch(
                            patchJson = PatchCodec.encode(proposal.patch),
                            summary = summary,
                            request = request,
                            actions = actions?.actions.orEmpty(),
                            lines = actions?.lines.orEmpty(),
                            requirements = requirements,
                        )
                    } else if (actions != null) {
                        dataProposals[id] = PendingActions(
                            actions.actions,
                            summary,
                            actions.lines,
                            actions.warnings,
                            requirements,
                        )
                    }
                    add(
                        AssistantEntry.Change(
                            id = id,
                            summary = summary,
                            lines = lines,
                            warnings = warnings,
                            isData = actions != null,
                            isPlayer = actions != null && actions.actions.all { it.isPlaybackAction() },
                            isDefinition = proposal != null,
                            requirements = requirements,
                        ),
                    )
                }
            }
            _state.update { it.copy(busy = false) }
            persist()
        }
    }

    private fun changeOutcomes(): List<String> = _state.value.entries.filterIsInstance<AssistantEntry.Change>().map { change ->
        when (change.status) {
            ChangeStatus.Pending, ChangeStatus.Applying -> "The user has not decided yet."
            ChangeStatus.Applied -> "The user applied it. It is done, not a proposal any more."
            ChangeStatus.Discarded -> "The user discarded it. Nothing was changed."
            ChangeStatus.Undone -> "The user applied it and then undid the layout change."
            ChangeStatus.Failed -> "It could not be applied${if (change.layoutApplied) " in full; the layout part was" else ""}."
        }
    }

    /**
     * Shows the layout part of a pending change in the app itself, without saving it. False when it
     * no longer fits the app, which the card then says. Its data actions run only on [apply].
     */
    fun preview(id: Int): Boolean {
        if (status(id) != ChangeStatus.Pending) return false
        val pending = proposals[id] ?: return false
        val failure = when (val patch = PatchCodec.decode(pending.patchJson)) {
            is DecodeResult.Failed -> "This proposal could not be read back. Ask again."

            is DecodeResult.Ok -> when (val result = engine.preview(previewKey(id), patch.value, pending.summary)) {
                is PatchResult.Applied -> return true
                is PatchResult.Rejected -> result.errors.firstOrNull()?.message
            }
        }
        proposals.remove(id)
        setStatus(id, ChangeStatus.Failed, failure)
        return false
    }

    /** The layout reply [id] offered was deleted or no longer opens: its button goes and it says so. */
    fun layoutGone(id: Int) {
        _state.update { state ->
            state.copy(
                entries = state.entries.map {
                    if (it is AssistantEntry.Reply && it.id == id) {
                        it.copy(text = "That layout was deleted or does not fit this version of Morphix.", isError = true, layoutId = null)
                    } else {
                        it
                    }
                },
            )
        }
        persist()
    }

    /** Adds the videos of reply [id] to the queue in order; the first starts when nothing is playing. */
    fun queueAll(id: Int) {
        val reply = _state.value.entries.firstOrNull { it.id == id } as? AssistantEntry.Reply ?: return
        if (reply.queued != null || reply.videos.isEmpty()) return
        // Set before the coroutine starts, so a second tap cannot queue them twice.
        setQueued(id, AssistantEntry.QUEUING)
        viewModelScope.launch {
            val added = reply.videos.count { core.perform(Action.QueueAdd(it.id)) is ActionResult.Ok }
            setQueued(
                id,
                when (added) {
                    reply.videos.size -> "Added to the queue"
                    0 -> "Could not be added to the queue"
                    else -> "$added of ${reply.videos.size} added to the queue"
                },
            )
            persist()
        }
    }

    private fun setQueued(id: Int, text: String) = _state.update { state ->
        state.copy(entries = state.entries.map { if (it is AssistantEntry.Reply && it.id == id) it.copy(queued = text) else it })
    }

    /** Leaves the preview; the change stays on its card. */
    fun endPreview() = engine.endPreview()

    /** The change being previewed, found by the engine's preview key. */
    fun previewed(key: String): AssistantEntry.Change? =
        _state.value.entries.firstOrNull { it is AssistantEntry.Change && previewKey(it.id) == key } as? AssistantEntry.Change

    /** Takes back the layout of an applied change while it is still the latest version. */
    fun undo(id: Int) {
        val versionId = (_state.value.entries.firstOrNull { it.id == id } as? AssistantEntry.Change)?.versionId ?: return
        viewModelScope.launch {
            if (engine.undoLast(versionId) is UndoResult.Undone) setStatus(id, ChangeStatus.Undone)
        }
    }

    /** Waits until an [apply] has finished, and says how. */
    suspend fun settled(id: Int): ChangeStatus? =
        state.map { status(id) }.first { it != ChangeStatus.Pending && it != ChangeStatus.Applying }

    private fun previewKey(id: Int) = "assistant:$id"

    fun apply(id: Int) {
        if (status(id) != ChangeStatus.Pending) return
        val patch = proposals[id]
        val actions = dataProposals[id]
        if (patch == null && actions == null) return
        // Mark it before the coroutine starts, so a second tap cannot run the same actions twice.
        setStatus(id, ChangeStatus.Applying)
        if (patch != null) applyCombined(id, patch) else actions?.let { perform(id, it) }
    }

    /**
     * Commits the layout once, then runs the actions in order. The committed version and the next
     * action index are saved, so an Apply cut off by process death resumes without committing the
     * patch again. If an action fails, the layout stays and the card says so.
     */
    private fun applyCombined(id: Int, pending: PendingPatch) {
        viewModelScope.launch {
            var current = pending
            if (current.committedVersionId == null) {
                val patch = (PatchCodec.decode(current.patchJson) as? DecodeResult.Ok)?.value
                if (patch == null) {
                    proposals.remove(id)
                    setStatus(id, ChangeStatus.Failed, "This proposal could not be read back. Ask again.")
                    return@launch
                }
                val headBefore = engine.state.value.head?.id
                when (val result = engine.apply(patch, VersionSource.Agent, current.summary, current.request)) {
                    is ApplyResult.Rejected -> {
                        // The definition changed since the proposal was made and the patch no longer fits.
                        proposals.remove(id)
                        setStatus(id, ChangeStatus.Failed, result.errors.firstOrNull()?.message)
                        return@launch
                    }

                    is ApplyResult.Committed -> {
                        current = current.copy(committedVersionId = result.versionId, nextAction = 0)
                        proposals[id] = current
                        // Persist the committed version before the first action, so a restart
                        // cannot commit the same patch twice.
                        setStatus(
                            id,
                            ChangeStatus.Applying,
                            layoutApplied = true,
                            // A patch that changed nothing made no version, so there is none to undo.
                            versionId = result.versionId.takeIf { it != headBefore },
                        )
                    }
                }
            } else {
                setStatus(id, ChangeStatus.Applying, layoutApplied = true)
            }
            if (current.actions.isEmpty()) {
                proposals.remove(id)
                setStatus(id, ChangeStatus.Applied, layoutApplied = true)
                return@launch
            }
            val results = current.lines.take(current.nextAction)
                .map { StepResult(it, ok = true) }
                .toMutableList()
            current.actions.forEachIndexed { index, action ->
                if (index < current.nextAction) return@forEachIndexed
                val label = current.lines.getOrNull(index) ?: "Step ${index + 1}"
                when (val result = core.perform(action)) {
                    is ActionResult.Rejected -> {
                        results += StepResult(label, ok = false, failure = result.message)
                        proposals.remove(id)
                        setStatus(
                            id,
                            ChangeStatus.Failed,
                            "$label failed: ${result.message}",
                            results.toList(),
                            layoutApplied = true,
                        )
                        return@launch
                    }

                    is ActionResult.Ok -> {
                        results += StepResult(label, ok = true)
                        current = current.copy(nextAction = index + 1)
                        proposals[id] = current
                        persist()
                    }
                }
            }
            proposals.remove(id)
            setStatus(id, ChangeStatus.Applied, steps = results.toList(), layoutApplied = true)
        }
    }

    /**
     * Runs confirmed data actions in order and stops at the first one the kernel rejects. Earlier
     * actions stay done, so the failure message says how far it got.
     */
    private fun perform(id: Int, proposal: PendingActions) {
        viewModelScope.launch {
            var current = proposal
            val results = current.lines.take(current.nextAction)
                .map { StepResult(it, ok = true) }
                .toMutableList()
            current.actions.forEachIndexed { index, action ->
                if (index < current.nextAction) return@forEachIndexed
                val label = current.lines.getOrNull(index) ?: "Step ${index + 1}"
                when (val result = core.perform(action)) {
                    is ActionResult.Rejected -> {
                        results += StepResult(label, ok = false, failure = result.message)
                        dataProposals.remove(id)
                        val done = if (index == 0) {
                            "Nothing was changed."
                        } else {
                            "The first $index of ${current.actions.size} steps were done."
                        }
                        setStatus(
                            id,
                            ChangeStatus.Failed,
                            "${current.lines.getOrNull(index) ?: "A step"} failed: ${result.message}. $done",
                            results.toList(),
                        )
                        return@launch
                    }

                    is ActionResult.Ok -> {
                        results += StepResult(label, ok = true)
                        current = current.copy(nextAction = index + 1)
                        dataProposals[id] = current
                        persist()
                    }
                }
            }
            dataProposals.remove(id)
            setStatus(id, ChangeStatus.Applied, steps = results.toList())
        }
    }

    fun discard(id: Int) {
        if (status(id) != ChangeStatus.Pending) return
        proposals.remove(id)
        dataProposals.remove(id)
        engine.endPreview(previewKey(id))
        setStatus(id, ChangeStatus.Discarded)
    }

    fun clear() {
        if (_state.value.busy) return
        conversation = emptyList()
        engine.endPreview()
        proposals.clear()
        dataProposals.clear()
        _state.update { it.copy(entries = emptyList()) }
        persist()
    }

    private fun status(id: Int) = (_state.value.entries.firstOrNull { it.id == id } as? AssistantEntry.Change)?.status

    private fun setStatus(
        id: Int,
        status: ChangeStatus,
        failure: String? = null,
        steps: List<StepResult> = emptyList(),
        layoutApplied: Boolean? = null,
        versionId: String? = null,
    ) {
        _state.update { state ->
            state.copy(
                entries = state.entries.map { entry ->
                    if (entry is AssistantEntry.Change && entry.id == id) {
                        entry.copy(
                            status = status,
                            failure = failure,
                            steps = steps.ifEmpty { entry.steps },
                            layoutApplied = layoutApplied ?: entry.layoutApplied,
                            versionId = versionId ?: entry.versionId,
                        )
                    } else {
                        entry
                    }
                },
            )
        }
        persist()
    }

    private fun add(entry: AssistantEntry) {
        _state.update { it.copy(entries = it.entries + entry) }
        persist()
    }

    private companion object {
        /** Enough for follow-ups; the saved session keeps the same window. */
        const val MAX_HISTORY = 40
    }
}

/** Player controls and downloads use the same confirmation path as collection changes. */
private fun com.morphix.core.api.Action.isPlaybackAction(): Boolean = when (this) {
    is com.morphix.core.api.Action.PlayerSleep,
    com.morphix.core.api.Action.PlayerSleepEndOfItem,
    com.morphix.core.api.Action.PlayerCancelSleep,
    is com.morphix.core.api.Action.PlayerAudioOnly,
    com.morphix.core.api.Action.QueueClear,
    is com.morphix.core.api.Action.DownloadSave,
    is com.morphix.core.api.Action.DownloadRemove,
    is com.morphix.core.api.Action.SettingsSet -> true

    else -> false
}
