package com.morphix.assistant

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.core.api.Row
import com.morphix.core.designsystem.MorphixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h800dp-xhdpi")
class ReplyRowTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a video in an answer opens on tap, and the queue button says what it did`() {
        val calls = mutableListOf<String>()
        var entry by mutableStateOf(
            AssistantEntry.Reply(
                1,
                "Two on chess.",
                videos = listOf("a", "b").map { Row.Video(it, "https://youtube.com/watch?v=$it", "Chess $it") },
            ),
        )
        compose.setContent {
            MorphixTheme {
                Surface {
                    ReplyRow(entry, onPreviewLayout = {}, onOpenVideo = { calls += "open $it" }, onQueue = { calls += "queue" })
                }
            }
        }
        compose.onNodeWithTag("answer-video:b").performClick()
        compose.onNodeWithText("Add all to queue").performClick()
        assertEquals(listOf("open b", "queue"), calls)

        entry = entry.copy(queued = "Added to the queue")
        compose.onNodeWithText("Added to the queue").assertExists()
        compose.onNodeWithTag("answer-queue").assertIsNotEnabled()
    }
}
