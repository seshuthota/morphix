package com.morphix.suggest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.api.UsageStore
import com.morphix.runtime.definition.PatchResult
import com.morphix.runtime.definition.Suggestion
import com.morphix.runtime.definition.UsageSuggestions
import com.morphix.runtime.definition.VersionSource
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

/**
 * The one suggestion offered on the start screen. Only with usage suggestions turned on in Settings:
 * the log is empty otherwise. After one was answered or passed by, no other follows until the app
 * is started again; Settings lists them all.
 */
@HiltViewModel
class SuggestionViewModel @Inject constructor(private val engine: DefinitionEngine, private val usage: UsageStore) : ViewModel() {
    private val done = MutableStateFlow(false)

    val offer: StateFlow<Suggestion?> = combine(
        usage.log,
        engine.state.map { it.experience }.distinctUntilChanged(),
        done,
    ) { log, experience, done ->
        if (done || experience == null) null else UsageSuggestions.compute(experience, log, usage.today()).firstOrNull()
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The suggestion being previewed; kept apart from [offer], which changes with the log. */
    private var tried: Suggestion? = null

    fun preview(suggestion: Suggestion): Boolean {
        val shown = engine.preview(KEY + suggestion.id, suggestion.patch, suggestion.title) is PatchResult.Applied
        if (shown) tried = suggestion
        return shown
    }

    fun isSuggestion(previewKey: String): Boolean = previewKey.startsWith(KEY)

    fun keep(onProblem: (String) -> Unit) {
        val suggestion = tried ?: return engine.endPreview()
        done.value = true
        viewModelScope.launch {
            if (engine.apply(suggestion.patch, VersionSource.Manual, suggestion.title) !is ApplyResult.Committed) {
                engine.endPreview()
                onProblem("The suggestion no longer fits. Nothing changed.")
            }
        }
    }

    /** "Not now": not offered again for [UsageSuggestions.SNOOZE_DAYS] days. */
    fun dismiss(suggestion: Suggestion) {
        done.value = true
        usage.dismiss(suggestion.id)
    }

    /** The user went elsewhere without answering. */
    fun passBy() {
        done.value = true
    }

    private companion object {
        const val KEY = "suggestion:"
    }
}
