package com.morphix.agent

import kotlinx.serialization.Serializable

/** One thing the user let the Assistant keep about them, e.g. "Learning Rust; likes short videos". */
@Serializable
data class MemoryNote(val id: String, val text: String, val createdAt: Long)

/**
 * The Assistant's memory (P7). The user sees every note and can delete any of them; the model gets
 * them with each request and adds or forgets notes only through the `remember` / `forget` tools.
 * Notes stay on the device except that, like the conversation, they are sent to the chosen model.
 */
interface MemoryNotes {
    fun all(): List<MemoryNote>

    /** Adds [text]; returns the note, or null when it is blank, too long, a duplicate or memory is full. */
    fun add(text: String): MemoryNote?

    fun remove(id: String): Boolean

    companion object {
        const val MAX_NOTES = 30
        const val MAX_LENGTH = 200

        /** The rule every store shares, so the tool's errors match what a store accepts. */
        fun problem(existing: List<MemoryNote>, text: String): String? = when {
            text.isBlank() -> "The note is empty."
            text.length > MAX_LENGTH -> "Keep a note under $MAX_LENGTH characters."
            existing.any { it.text.equals(text.trim(), ignoreCase = true) } -> "That is already remembered."
            existing.size >= MAX_NOTES -> "Memory is full ($MAX_NOTES notes); ask the user which to forget."
            else -> null
        }
    }
}

/** Notes in memory only, for tests and the eval. */
class InMemoryNotes(private val clock: () -> Long = System::currentTimeMillis) : MemoryNotes {
    private val notes = mutableListOf<MemoryNote>()
    private var next = 0

    @Synchronized
    override fun all(): List<MemoryNote> = notes.toList()

    @Synchronized
    override fun add(text: String): MemoryNote? {
        if (MemoryNotes.problem(notes, text) != null) return null
        return MemoryNote("m${next++}", text.trim(), clock()).also { notes += it }
    }

    @Synchronized
    override fun remove(id: String): Boolean = notes.removeAll { it.id == id }
}
