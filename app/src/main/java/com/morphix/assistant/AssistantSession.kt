package com.morphix.assistant

import android.content.Context
import com.morphix.agent.ChatMessage
import com.morphix.agent.Requirement
import com.morphix.agent.TimedVideo
import com.morphix.core.api.Action
import com.morphix.core.api.Row
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Everything the Assistant needs to pick up where it was after the process dies: what the user
 * saw, what the model was told, and the changes still waiting for Apply or Confirm.
 *
 * A pending layout change keeps only its patch (as JSON) and summary; Apply validates it against
 * the definition head at that moment, exactly as before. [inFlight] is a request that was still
 * being answered when the app stopped; it is reported, not re-sent, since sending costs tokens.
 */
@Serializable
data class AssistantSession(
    val entries: List<SavedEntry> = emptyList(),
    val conversation: List<ChatMessage> = emptyList(),
    val pendingPatches: Map<Int, PendingPatch> = emptyMap(),
    val pendingActions: Map<Int, PendingActions> = emptyMap(),
    val nextId: Int = 0,
    val inFlight: String? = null,
)

@Serializable
data class PendingPatch(
    val patchJson: String,
    val summary: String,
    val request: String,
    /** Actions shown and run with this patch, after it is committed. */
    val actions: List<Action> = emptyList(),
    /** One line per action, in the same order, for the card and the failure message. */
    val lines: List<String> = emptyList(),
    /** The parts of the request, saved so the card still shows them after a restart. */
    val requirements: List<Requirement> = emptyList(),
    /** Set once the definition version is committed, so a resumed Apply does not commit it again. */
    val committedVersionId: String? = null,
    /** The index of the next action to run; earlier ones already ran. */
    val nextAction: Int = 0,
) {
    val hasActions: Boolean get() = actions.isNotEmpty()
}

/** One confirmed action's result, so a partial run can say exactly where it stopped. */
@Serializable
data class StepResult(val label: String, val ok: Boolean, val failure: String? = null)

@Serializable
data class PendingActions(
    val actions: List<Action>,
    val summary: String,
    val lines: List<String>,
    val warnings: List<String> = emptyList(),
    val requirements: List<Requirement> = emptyList(),
    /** The index of the next action to run; earlier ones already ran. */
    val nextAction: Int = 0,
)

/** [AssistantEntry] in a stable, saved shape. */
@Serializable
data class SavedEntry(
    val id: Int,
    val kind: String,
    val text: String = "",
    val isError: Boolean = false,
    val lines: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val status: ChangeStatus = ChangeStatus.Pending,
    val failure: String? = null,
    val isData: Boolean = false,
    val isPlayer: Boolean = false,
    val isDefinition: Boolean = true,
    val steps: List<StepResult> = emptyList(),
    val requirements: List<Requirement> = emptyList(),
    val layoutApplied: Boolean = false,
    val versionId: String? = null,
    val layoutId: String? = null,
    val videos: List<Row.Video> = emptyList(),
    val queued: String? = null,
    val aboutId: String? = null,
    val aboutSec: Long = 0,
) {
    fun toEntry(): AssistantEntry = when (kind) {
        USER -> AssistantEntry.User(id, text)

        CHANGE -> AssistantEntry.Change(
            id,
            text,
            lines,
            warnings,
            status,
            failure,
            isData,
            isPlayer,
            isDefinition,
            steps,
            requirements,
            layoutApplied,
            versionId,
        )

        REMEMBERED -> AssistantEntry.Remembered(id, failure.orEmpty(), text, forgotten = isError)

        else -> AssistantEntry.Reply(id, text, isError, layoutId, videos, queued, aboutId?.let { TimedVideo(it, aboutSec) })
    }

    companion object {
        const val USER = "user"
        const val REPLY = "reply"
        const val CHANGE = "change"

        /** The note id rides in `failure` and "forgotten" in `isError`, to keep one flat shape. */
        const val REMEMBERED = "remembered"

        fun of(entry: AssistantEntry): SavedEntry = when (entry) {
            is AssistantEntry.User -> SavedEntry(entry.id, USER, entry.text)

            is AssistantEntry.Reply -> SavedEntry(
                entry.id,
                REPLY,
                entry.text,
                isError = entry.isError,
                layoutId = entry.layoutId,
                videos = entry.videos,
                // Cut off while adding: the button is offered again.
                queued = entry.queued?.takeIf { it != AssistantEntry.QUEUING },
                aboutId = entry.about?.id,
                aboutSec = entry.about?.durationSec ?: 0,
            )

            is AssistantEntry.Remembered -> SavedEntry(entry.id, REMEMBERED, entry.text, isError = entry.forgotten, failure = entry.noteId)

            is AssistantEntry.Change -> SavedEntry(
                entry.id,
                CHANGE,
                entry.summary,
                lines = entry.lines,
                warnings = entry.warnings,
                status = entry.status,
                failure = entry.failure,
                isData = entry.isData,
                isPlayer = entry.isPlayer,
                isDefinition = entry.isDefinition,
                steps = entry.steps,
                requirements = entry.requirements,
                layoutApplied = entry.layoutApplied,
                versionId = entry.versionId,
            )
        }
    }
}

/** Where the session is kept. [load] returns null when there is none or it cannot be read. */
interface AssistantSessionStore {
    fun load(): AssistantSession?

    /** Null forgets the session. */
    fun save(session: AssistantSession?)

    object None : AssistantSessionStore {
        override fun load(): AssistantSession? = null

        override fun save(session: AssistantSession?) = Unit
    }
}

/**
 * One JSON file in the app's private files. Written whole through a temp file and a rename, so a
 * kill during a write leaves the previous session rather than a half-written one.
 */
class FileAssistantSessionStore(private val file: File) : AssistantSessionStore {
    constructor(context: Context) : this(File(context.filesDir, FILE_NAME))

    override fun load(): AssistantSession? = runCatching {
        if (!file.exists()) return null
        json.decodeFromString(AssistantSession.serializer(), file.readText())
    }.getOrNull()

    @Synchronized
    override fun save(session: AssistantSession?) {
        runCatching {
            if (session == null) {
                file.delete()
                return
            }
            val temp = File(file.parentFile, "$FILE_NAME.tmp")
            temp.writeText(json.encodeToString(AssistantSession.serializer(), session))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    private companion object {
        const val FILE_NAME = "assistant_session.json"
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }
    }
}
