package com.morphix.assistant

import android.content.Context
import com.morphix.agent.MemoryNote
import com.morphix.agent.MemoryNotes
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The Assistant's memory notes, observable for the Memory list. */
interface MemoryNoteStore : MemoryNotes {
    val notes: StateFlow<List<MemoryNote>>
}

/** Notes in one JSON file in the app's private files, rewritten whole on each change. */
class FileMemoryNoteStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) : MemoryNoteStore {
    constructor(context: Context) : this(File(context.filesDir, "assistant_memory.json"))

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MemoryNote.serializer())
    private val state = MutableStateFlow(load())
    override val notes: StateFlow<List<MemoryNote>> = state.asStateFlow()

    override fun all(): List<MemoryNote> = state.value

    @Synchronized
    override fun add(text: String): MemoryNote? {
        if (MemoryNotes.problem(state.value, text) != null) return null
        val note = MemoryNote(UUID.randomUUID().toString().take(8), text.trim(), clock())
        write(state.value + note)
        return note
    }

    @Synchronized
    override fun remove(id: String): Boolean {
        if (state.value.none { it.id == id }) return false
        write(state.value.filterNot { it.id == id })
        return true
    }

    private fun load(): List<MemoryNote> = runCatching {
        if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyList()
    }.getOrDefault(emptyList())

    private fun write(notes: List<MemoryNote>) {
        state.value = notes
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(serializer, notes))
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }
}
