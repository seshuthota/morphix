package com.morphix.feature.settings

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.core.model.AppSettings
import org.junit.Rule
import org.junit.Test

class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun settingsRowsRender() {
        compose.setContent {
            MorphixTheme {
                SettingsContent(
                    settings = AppSettings(),
                    themeMode = com.morphix.core.model.ThemeMode.System,
                    dynamicColor = true,
                    snackbar = SnackbarHostState(),
                    onBack = {},
                    onTheme = {},
                    onDynamicColor = {},
                    onWifiQuality = {},
                    onMobileQuality = {},
                    onSpeed = {},
                    defaultSpeed = 1f,
                    onBackgroundPlayback = {},
                    onAutoplayNext = {},
                    onClearFeed = {},
                    onClearSearch = {},
                    onClearHistory = {},
                    onImport = {},
                    onExport = {},
                )
            }
        }

        compose.onNodeWithText("Settings").assertIsDisplayed()
        compose.onNodeWithText("Theme").assertIsDisplayed()
        compose.onNodeWithText("Dynamic color").assertIsDisplayed()
        compose.onNodeWithText("Default quality on Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("Background playback").assertIsDisplayed()
    }
}
