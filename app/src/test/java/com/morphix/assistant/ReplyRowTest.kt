package com.morphix.assistant

import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.morphix.agent.TimedVideo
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

    private fun links(text: String, seconds: Long? = 600) =
        answerText(text, seconds?.let { TimedVideo("v", it) }, Color.Red) { _, _ -> }.let { shown ->
            shown.text to shown.getLinkAnnotations(0, shown.length).map { shown.text.substring(it.start, it.end) }
        }

    @Test
    fun `times inside the video are links and marks become bullets and bold`() {
        assertEquals(
            "Points\n• Owners (1:02)\n• Moves 2:10–3:00" to listOf("1:02", "2:10", "3:00"),
            links("## Points\n- **Owners (1:02)**\n* Moves 2:10–3:00"),
        )
        // Past the end, not a time, or an answer that is not about one video.
        assertEquals(emptyList<String>(), links("at 11:00, 4:75, 12:345").second)
        assertEquals(emptyList<String>(), links("at 1:02", null).second)
        assertEquals(listOf("1:02:03"), links("(1:02:03)", 7_200).second)
    }

    @Test
    fun `tapping a time goes there`() {
        val calls = mutableListOf<String>()
        compose.setContent {
            MorphixTheme {
                Surface {
                    ReplyRow(
                        AssistantEntry.Reply(1, "1:02", about = TimedVideo("v", 600)),
                        onPreviewLayout = {},
                        onOpenVideo = {},
                        onQueue = {},
                        onOpenAt = { id, at -> calls += "$id $at" },
                    )
                }
            }
        }
        compose.onNodeWithText("1:02").performClick()
        assertEquals(listOf("v 62000"), calls)
    }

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
