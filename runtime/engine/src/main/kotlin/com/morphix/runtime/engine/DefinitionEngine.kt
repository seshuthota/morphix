package com.morphix.runtime.engine

import com.morphix.core.api.CapabilityCatalog
import com.morphix.runtime.definition.ChangedPlaces
import com.morphix.runtime.definition.DecodeResult
import com.morphix.runtime.definition.DefinitionError
import com.morphix.runtime.definition.DefinitionPipeline
import com.morphix.runtime.definition.DefinitionVersionStore
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ExperienceCodec
import com.morphix.runtime.definition.ExperienceValidator
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchCodec
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.SCHEMA_VERSION
import com.morphix.runtime.definition.StoredVersion
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.definition.defaultExperience
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How the engine obtained the definition at launch. */
sealed interface LoadReport {
    /** The stored head decoded and validated. */
    data class Head(val versionId: String) : LoadReport

    /** The store was empty; the seed was committed. */
    data class Seeded(val versionId: String) : LoadReport

    /** The head was an older schema; the migrated definition was committed as a new version. */
    data class Upgraded(
        val fromVersion: Int,
        val previousId: String,
        val versionId: String,
    ) : LoadReport

    /**
     * The head was invalid; the nearest valid ancestor became the head (upgraded first when it was
     * an older schema, in which case [versionId] is the upgraded copy). [restoredAt] is when the
     * restored version was first saved, so the user can be told which layout came back.
     */
    data class FellBack(
        val brokenId: String,
        val versionId: String,
        val errors: List<DefinitionError>,
        val restoredAt: Long = 0,
    ) : LoadReport

    /** No stored version was usable; the built-in default was committed. */
    data class BuiltInDefault(
        val brokenId: String,
        val versionId: String,
        val errors: List<DefinitionError>,
    ) : LoadReport
}

sealed interface ApplyResult {
    data class Committed(
        val versionId: String,
        val experience: Experience,
        val warnings: List<DefinitionError> = emptyList(),
    ) : ApplyResult

    data class Rejected(val errors: List<DefinitionError>) : ApplyResult
}

sealed interface UndoResult {
    data class Undone(val versionId: String, val summary: String) : UndoResult

    data object NothingToUndo : UndoResult

    data class Failed(val errors: List<DefinitionError>) : UndoResult
}

data class VersionInfo(
    val id: String,
    val parentId: String?,
    val source: VersionSource,
    val summary: String,
    val request: String?,
    val createdAt: Long,
)

/**
 * A proposed change the user is trying out. It is drawn but not saved: screens, tabs and theme show
 * [experience], while workflows, the Assistant and playback defaults keep to the saved definition.
 */
data class Preview(
    /** Whatever the caller needs to recognise its own preview. */
    val key: String,
    val summary: String,
    val experience: Experience,
    val places: ChangedPlaces,
)

data class EngineState(
    val experience: Experience? = null,
    val head: VersionInfo? = null,
    val loadReport: LoadReport? = null,
    val preview: Preview? = null,
) {
    /** What the app should draw: the preview while there is one, the saved definition otherwise. */
    val shown: Experience? get() = preview?.experience ?: experience

    val canUndo: Boolean get() = head?.parentId != null
}

/**
 * Owns the current Experience Definition (plan §4.6): load head → apply patch → validate → commit →
 * publish. Undo moves the head to the parent; reset commits the built-in default as a new version so
 * it can itself be undone. A mutex serialises every mutation.
 */
class DefinitionEngine(
    private val store: DefinitionVersionStore,
    private val catalog: CapabilityCatalog = CapabilityCatalog.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** Null until [start] has loaded a definition. */
    val current: Experience? get() = _state.value.experience

    /**
     * Loads the head, falling back to the nearest valid ancestor and then to the built-in default.
     * [seed] is used only when the store is empty. [upgrade] runs when a stored head was written by
     * an older schema, before the migrated definition is committed as a new version. Idempotent.
     */
    suspend fun start(
        upgrade: suspend (Experience, Int) -> Experience = { experience, _ -> experience },
        seed: suspend () -> Experience = { defaultExperience() },
    ): LoadReport = mutex.withLock {
        _state.value.loadReport?.let { return it }
        val head = store.head()
        val report = if (head == null) {
            val seeded = seed().takeIf { ExperienceValidator.validate(it, catalog).isEmpty() } ?: defaultExperience()
            val version = commitLocked(seeded, parentId = null, VersionSource.Default, "Default experience", null)
            LoadReport.Seeded(version.id)
        } else {
            loadWithFallback(head, upgrade, seed)
        }
        _state.update { it.copy(loadReport = report) }
        report
    }

    private suspend fun loadWithFallback(
        head: StoredVersion,
        upgrade: suspend (Experience, Int) -> Experience,
        seed: suspend () -> Experience,
    ): LoadReport {
        val headErrors = when (val decoded = ExperienceCodec.decodeValid(head.json, catalog)) {
            is DecodeResult.Ok -> return publishLoaded(head, decoded.value, upgrade)
            is DecodeResult.Failed -> decoded.errors
        }
        var cursor = head.parentId
        var steps = 0
        while (cursor != null && steps < DefinitionVersionStore.MAX_VERSIONS) {
            val candidate = store.get(cursor) ?: break
            val decoded = ExperienceCodec.decodeValid(candidate.json, catalog)
            if (decoded is DecodeResult.Ok) {
                // Still a fallback when the ancestor also needs an upgrade: the broken head is the
                // news the user has to hear, not the schema step.
                if (needsUpgrade(candidate)) {
                    val upgraded = upgrade(decoded.value, fromVersion(candidate))
                    val version = commitLocked(upgraded, candidate.id, VersionSource.Default, upgradeSummary(), null)
                    return LoadReport.FellBack(head.id, version.id, headErrors, candidate.createdAt)
                }
                store.moveHead(candidate.id)
                publish(candidate, decoded.value)
                return LoadReport.FellBack(head.id, candidate.id, headErrors, candidate.createdAt)
            }
            cursor = candidate.parentId
            steps++
        }
        // The seed carries the user's theme and speed from settings; a recovery keeps them too.
        val recovered = seed().takeIf { ExperienceValidator.validate(it, catalog).isEmpty() } ?: defaultExperience()
        val version = commitLocked(recovered, parentId = null, VersionSource.Default, "Recovered: built-in default", null)
        return LoadReport.BuiltInDefault(head.id, version.id, headErrors)
    }

    private suspend fun publishLoaded(
        version: StoredVersion,
        experience: Experience,
        upgrade: suspend (Experience, Int) -> Experience,
    ): LoadReport {
        if (!needsUpgrade(version)) {
            publish(version, experience)
            return LoadReport.Head(version.id)
        }
        val from = fromVersion(version)
        val upgraded = upgrade(experience, from)
        val committed = commitLocked(upgraded, version.id, VersionSource.Default, upgradeSummary(), null)
        return LoadReport.Upgraded(from, version.id, committed.id)
    }

    private fun needsUpgrade(version: StoredVersion): Boolean =
        (ExperienceCodec.storedVersion(version.json) ?: SCHEMA_VERSION) < SCHEMA_VERSION

    private fun fromVersion(version: StoredVersion): Int =
        ExperienceCodec.storedVersion(version.json) ?: SCHEMA_VERSION

    private fun upgradeSummary() = "Upgrade to schema $SCHEMA_VERSION"

    /** Applies, validates and commits [patch] on top of the current head. */
    suspend fun apply(
        patch: Patch,
        source: VersionSource = VersionSource.Manual,
        summary: String,
        request: String? = null,
    ): ApplyResult = commit(source, summary, request) { DefinitionPipeline.apply(it, patch, catalog) }

    private suspend fun commit(
        source: VersionSource,
        summary: String,
        request: String?,
        change: (Experience) -> PatchResult,
    ): ApplyResult = mutex.withLock {
        val current = _state.value.experience ?: return notLoaded()
        when (val result = change(current)) {
            is PatchResult.Rejected -> ApplyResult.Rejected(result.errors)

            is PatchResult.Applied -> {
                if (result.experience == current) {
                    _state.update { it.copy(preview = null) }
                    ApplyResult.Committed(_state.value.head!!.id, current, result.warnings)
                } else {
                    val version = commitLocked(result.experience, _state.value.head?.id, source, summary, request)
                    ApplyResult.Committed(version.id, result.experience, result.warnings)
                }
            }
        }
    }

    /** Decodes and applies a hand-written patch (debug panel). */
    suspend fun applyJson(
        json: String,
        source: VersionSource = VersionSource.Manual,
        summary: String,
        request: String? = null,
    ): ApplyResult = when (val decoded = PatchCodec.decode(json)) {
        is DecodeResult.Failed -> ApplyResult.Rejected(decoded.errors)
        is DecodeResult.Ok -> apply(decoded.value, source, summary, request)
    }

    /** Validates without committing. */
    fun dryRun(patch: Patch): PatchResult {
        val current = _state.value.experience ?: return PatchResult.Rejected(notLoaded().errors)
        return DefinitionPipeline.apply(current, patch, catalog)
    }

    /**
     * Shows [patch] on top of the saved definition without saving it. It ends with [endPreview], or
     * by itself when any version is published, because it was made for the definition of that moment.
     */
    fun preview(key: String, patch: Patch, summary: String): PatchResult =
        preview(key, summary) { DefinitionPipeline.apply(it, patch, catalog) }

    /** Shows a whole other definition, such as a saved layout, made from the current one by [layout]. */
    fun previewLayout(key: String, summary: String, layout: (current: Experience) -> Experience): PatchResult =
        preview(key, summary) { checked(layout(it)) }

    /** Replaces the whole definition with [layout] of the current one, as a new, undoable version. */
    suspend fun applyLayout(
        summary: String,
        source: VersionSource = VersionSource.Manual,
        layout: (current: Experience) -> Experience,
    ): ApplyResult = commit(source, summary, null) { checked(layout(it)) }

    private fun checked(experience: Experience): PatchResult {
        val report = ExperienceValidator.check(experience, catalog)
        return if (report.isValid) PatchResult.Applied(experience, report.warnings) else PatchResult.Rejected(report.errors)
    }

    private fun preview(key: String, summary: String, change: (Experience) -> PatchResult): PatchResult {
        while (true) {
            val state = _state.value
            val current = state.experience ?: return PatchResult.Rejected(notLoaded().errors)
            val result = change(current)
            if (result !is PatchResult.Applied) return result
            val preview = Preview(key, summary, result.experience, ChangedPlaces.between(current, result.experience))
            // A version saved in the meantime wins; try again on top of it.
            if (_state.compareAndSet(state, state.copy(preview = preview))) return result
        }
    }

    /** Back to the saved definition. With a [key], only when that preview is the one shown. */
    fun endPreview(key: String? = null) {
        _state.update { if (key == null || it.preview?.key == key) it.copy(preview = null) else it }
    }

    /**
     * Moves the head to its parent. Never touches user data (D6). With [versionId], only when that
     * version is still the latest one.
     */
    suspend fun undoLast(versionId: String? = null): UndoResult = mutex.withLock {
        val head = _state.value.head ?: return UndoResult.NothingToUndo
        if (versionId != null && head.id != versionId) return UndoResult.NothingToUndo
        val parentId = head.parentId ?: return UndoResult.NothingToUndo
        val parent = store.get(parentId) ?: return UndoResult.NothingToUndo
        when (val decoded = ExperienceCodec.decodeValid(parent.json, catalog)) {
            is DecodeResult.Failed -> UndoResult.Failed(decoded.errors)

            is DecodeResult.Ok -> {
                if (!store.moveHead(parent.id)) return UndoResult.NothingToUndo
                publish(parent, decoded.value)
                UndoResult.Undone(parent.id, head.summary)
            }
        }
    }

    /** Commits the built-in default as a new, undoable version. */
    suspend fun resetToDefault(): ApplyResult = mutex.withLock {
        _state.value.experience ?: return notLoaded()
        val default = defaultExperience()
        val version = commitLocked(default, _state.value.head?.id, VersionSource.Default, "Reset to default", null)
        ApplyResult.Committed(version.id, default)
    }

    suspend fun listVersions(limit: Int = 50): List<VersionInfo> = store.list(limit).map { it.info() }

    private suspend fun commitLocked(
        experience: Experience,
        parentId: String?,
        source: VersionSource,
        summary: String,
        request: String?,
    ): StoredVersion {
        val version = StoredVersion(
            id = newId(),
            parentId = parentId,
            json = ExperienceCodec.encode(experience),
            source = source,
            summary = summary,
            request = request,
            createdAt = clock(),
        )
        store.commit(version)
        publish(version, experience)
        return version
    }

    private fun publish(version: StoredVersion, experience: Experience) {
        _state.update { it.copy(experience = experience, head = version.info(), preview = null) }
    }

    private fun StoredVersion.info() = VersionInfo(id, parentId, source, summary, request, createdAt)

    private fun notLoaded() = ApplyResult.Rejected(
        listOf(DefinitionError("not_loaded", "engine", "The definition has not loaded yet.", "Try again in a moment.")),
    )
}
