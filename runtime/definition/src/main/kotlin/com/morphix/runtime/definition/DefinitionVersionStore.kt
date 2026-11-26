package com.morphix.runtime.definition

/** Who produced a version. Presets are deferred (review R1). */
enum class VersionSource(val wire: String) {
    Default("default"),
    Manual("manual"),
    Agent("agent"),
    ;

    companion object {
        fun fromWire(value: String): VersionSource = entries.firstOrNull { it.wire == value } ?: Manual
    }
}

/**
 * One stored definition snapshot. Plain values only: no `Experience` type crosses the port, so the
 * storage layer never needs the schema classes.
 */
data class StoredVersion(
    val id: String,
    val parentId: String?,
    val json: String,
    val source: VersionSource,
    val summary: String,
    val request: String?,
    val createdAt: Long,
)

/**
 * The port the definition engine stores versions through (review R1). `data/local` implements it
 * with Room and owns the atomic "insert version + move head" transaction and pruning.
 *
 * Only the current layout and the one before it are kept: the built-in default is always there to
 * reset to, and one step back is enough for Undo and for recovering from a layout that fails to load.
 * There is no long version history.
 */
interface DefinitionVersionStore {
    /** The version the head points at, or null when nothing is stored yet. */
    suspend fun head(): StoredVersion?

    suspend fun get(id: String): StoredVersion?

    /** Atomically inserts [version] and moves the head to it, then drops all but the head and its parent. */
    suspend fun commit(version: StoredVersion)

    /** Moves the head to an existing version (undo, fallback). Returns false when [id] is unknown. */
    suspend fun moveHead(id: String): Boolean

    /** Newest first. */
    suspend fun list(limit: Int): List<StoredVersion>

    companion object {
        /** The head and its parent. */
        const val MAX_VERSIONS = 2
    }
}
