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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val feedRepository: FeedRepository,
    private val searchHistory: SearchHistoryRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun setTheme(mode: ThemeMode) = update { it.copy(themeMode = mode) }

    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }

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
