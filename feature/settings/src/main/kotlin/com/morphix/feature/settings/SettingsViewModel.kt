package com.morphix.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.morphix.core.model.AppSettings
import com.morphix.core.model.ThemeMode
import com.morphix.core.model.VideoQuality
import com.morphix.data.local.FeedRepository
import com.morphix.data.local.SearchHistoryRepository
import com.morphix.data.local.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.morphix.runtime.definition.Patch
import com.morphix.runtime.definition.PatchOp
import com.morphix.runtime.definition.ThemeSpec
import com.morphix.runtime.definition.VersionSource
import com.morphix.runtime.engine.ApplyResult
import com.morphix.runtime.engine.DefinitionEngine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val feedRepository: FeedRepository,
    private val searchHistory: SearchHistoryRepository,
    private val definitionEngine: DefinitionEngine,
) : ViewModel() {

    /**
     * Theme comes from the Experience Definition (review R3), not from [AppSettings]. The rows
     * write `set_theme` patches with source = manual, so they are versioned and undoable.
     */
    val theme: StateFlow<ThemeSpec> = definitionEngine.state
        .map { it.experience?.theme ?: ThemeSpec() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), definitionEngine.current?.theme ?: ThemeSpec())

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun setTheme(mode: ThemeMode) {
        val (wire, label) = when (mode) {
            ThemeMode.System -> "system" to "System"
            ThemeMode.Light -> "light" to "Light"
            ThemeMode.Dark -> "dark" to "Dark"
        }
        applyTheme(buildJsonObject { put("mode", wire) }, "Theme: $label")
    }

    fun setDynamicColor(enabled: Boolean) =
        applyTheme(buildJsonObject { put("dynamicColor", enabled) }, if (enabled) "Dynamic colour on" else "Dynamic colour off")

    private fun applyTheme(changes: JsonObject, summary: String) {
        viewModelScope.launch {
            val result = definitionEngine.apply(
                Patch(listOf(PatchOp.SetTheme(changes))),
                source = VersionSource.Manual,
                summary = summary,
            )
            if (result is ApplyResult.Rejected) {
                _message.value = "Theme not changed: ${result.errors.first().message}"
            }
        }
    }

    fun setWifiQuality(quality: VideoQuality) = update { it.copy(wifiQuality = quality) }

    fun setMobileQuality(quality: VideoQuality) = update { it.copy(mobileQuality = quality) }

    fun setBackgroundPlayback(enabled: Boolean) = update { it.copy(backgroundPlayback = enabled) }

    fun setAutoplayNext(enabled: Boolean) = update { it.copy(autoplayNext = enabled) }

    fun setDefaultSpeed(speed: Float) = update { it.copy(defaultSpeed = speed) }

    fun clearFeedCache() {
        viewModelScope.launch {
            feedRepository.clearCache()
            _message.value = "Feed cache cleared"
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            searchHistory.clear()
            _message.value = "Search history cleared"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }
}
