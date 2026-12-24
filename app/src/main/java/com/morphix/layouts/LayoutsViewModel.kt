package com.morphix.layouts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.runtime.definition.DecodeResult
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.definition.ExperienceCodec
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.layoutOnto
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [inUse] when switching to it would change nothing; [readable] false when this app cannot open it. */
data class LayoutRow(val id: String, val name: String, val savedAt: Long, val inUse: Boolean, val readable: Boolean)

/** Saves the current layout under a name, and brings a saved one back through a preview. */
@HiltViewModel
class LayoutsViewModel @Inject constructor(private val engine: DefinitionEngine, private val store: SavedLayoutStore) : ViewModel() {
    val rows: StateFlow<List<LayoutRow>> = combine(
        store.layouts.map { all -> all.map { it to read(it) } },
        engine.state.map { it.experience }.distinctUntilChanged(),
    ) { layouts, current ->
        layouts.map { (layout, saved) ->
            LayoutRow(
                id = layout.id,
                name = layout.name,
                savedAt = layout.savedAt,
                inUse = saved != null && current != null && layoutOnto(current, saved) == current,
                readable = saved != null,
            )
        }.sortedBy { it.name.lowercase() }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What went wrong with the last tap, for the sheet. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem

    fun exists(name: String): Boolean = store.named(name) != null

    fun save(name: String) {
        val current = engine.current ?: return
        report(store.save(name, ExperienceCodec.encode(current))) {
            if (store.layouts.value.size >= SavedLayoutStore.MAX_LAYOUTS) {
                "There is room for ${SavedLayoutStore.MAX_LAYOUTS} layouts. Delete one first."
            } else {
                "The layout could not be saved."
            }
        }
    }

    fun rename(id: String, name: String) = report(store.rename(id, name)) { "Another layout is called that." }

    fun delete(id: String) = report(store.delete(id)) { "The layout could not be deleted." }

    /** Shows the layout in the app without switching to it yet. */
    fun preview(id: String): Boolean {
        val layout = store.layouts.value.firstOrNull { it.id == id } ?: return false
        val saved = read(layout)
        val shown =
            saved != null && engine.previewLayout(KEY + id, "Layout: ${layout.name}") { layoutOnto(it, saved) } is PatchResult.Applied
        report(shown) { "This layout does not fit this version of Morphix." }
        return shown
    }

    fun isLayout(previewKey: String): Boolean = previewKey.startsWith(KEY)

    /** Switches to the layout being previewed under [previewKey]; one Undo switches back. */
    fun use(previewKey: String, onProblem: (String) -> Unit) {
        val layout = store.layouts.value.firstOrNull { KEY + it.id == previewKey }
        val saved = layout?.let(::read)
        viewModelScope.launch {
            val result = if (saved == null) null else engine.applyLayout("Layout: ${layout.name}") { layoutOnto(it, saved) }
            if (result !is ApplyResult.Committed) {
                engine.endPreview(previewKey)
                onProblem("The layout could not be used. Nothing changed.")
            }
        }
    }

    fun clearProblem() {
        _problem.value = null
    }

    private fun read(layout: SavedLayout): Experience? = (ExperienceCodec.decodeValid(layout.json) as? DecodeResult.Ok)?.value

    private fun report(ok: Boolean, problem: () -> String) {
        _problem.value = if (ok) null else problem()
    }

    private companion object {
        const val KEY = "layout:"
    }
}
