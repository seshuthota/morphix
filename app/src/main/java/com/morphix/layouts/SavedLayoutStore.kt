package com.morphix.layouts

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A layout kept under a name. [json] is the definition as the engine stores its versions. */
@Serializable
data class SavedLayout(val id: String, val name: String, val json: String, val savedAt: Long)

/**
 * The user's named layouts, in one JSON file that is written whole through a temp file. A change
 * reaches [layouts] only once it is on disk, so the list never shows something that would be lost.
 */
class SavedLayoutStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SavedLayout.serializer())
    private val state = MutableStateFlow(load())
    val layouts: StateFlow<List<SavedLayout>> = state.asStateFlow()

    fun named(name: String): SavedLayout? = state.value.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Saves [definition] as [name], over the layout of that name if there is one. False when it was not saved. */
    @Synchronized
    fun save(name: String, definition: String): Boolean {
        val title = name.trim().take(MAX_NAME)
        if (title.isEmpty()) return false
        val old = named(title)
        if (old == null && state.value.size >= MAX_LAYOUTS) return false
        val layout = SavedLayout(old?.id ?: UUID.randomUUID().toString(), title, definition, clock())
        return write(if (old == null) state.value + layout else state.value.map { if (it.id == old.id) layout else it })
    }

    /** False when another layout has the name already. */
    @Synchronized
    fun rename(id: String, name: String): Boolean {
        val title = name.trim().take(MAX_NAME)
        if (title.isEmpty() || named(title)?.let { it.id != id } == true) return false
        return write(state.value.map { if (it.id == id) it.copy(name = title) else it })
    }

    @Synchronized
    fun delete(id: String): Boolean = write(state.value.filterNot { it.id == id })

    private fun load(): List<SavedLayout> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse {
            // Set aside rather than overwritten by the next save.
            file.renameTo(File(file.parentFile, "${file.name}.unreadable"))
            emptyList()
        }
    }

    private fun write(layouts: List<SavedLayout>): Boolean = runCatching {
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(serializer, layouts))
        check(temp.renameTo(file))
        state.value = layouts
    }.isSuccess

    companion object {
        const val FILE_NAME = "saved_layouts.json"
        const val MAX_NAME = 40

        /** Keeps the file under the size a backup takes along. */
        const val MAX_LAYOUTS = 15
    }
}
