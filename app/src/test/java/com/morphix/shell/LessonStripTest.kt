package com.morphix.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.morphix.core.designsystem.MorphixTheme
import com.morphix.data.local.LessonPath
import com.morphix.feature.video.LessonList
import com.morphix.feature.video.LessonStrip
import java.io.File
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
class LessonStripTest {
    @get:Rule
    val compose = createComposeRule()

    private val path = LessonPath(
        "rust-path",
        "Rust from scratch",
        (1..30).map {
            LessonPath.Lesson("v$it", "Lesson about thing number $it", "Topic ${(it + 2) / 3}", 60L * it, done = it < 14)
        },
    )

    @Test
    fun `the strip says where this lesson is and goes to the next`() {
        val opened = mutableListOf<String>()
        compose.setContent { MorphixTheme { Surface { LessonStrip(path, "v14", onOpen = { opened += it }) } } }
        compose.onNodeWithText("Rust from scratch · Lesson 14 of 30").assertIsDisplayed()
        compose.onNodeWithText("Next: Lesson about thing number 15").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next lesson").performClick()
        assertEquals(listOf("v15"), opened)
    }

    @Test
    fun `a lesson can be known already or not understood, and a done one taken back`() {
        val said = mutableListOf<String>()
        compose.setContent {
            MorphixTheme {
                Surface {
                    Column {
                        listOf("v14", "v13").forEach { id ->
                            LessonStrip(path, id, onOpen = {}, onDone = { said += "$id $it" }, onNotUnderstood = { said += "$id lost" })
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("I know this").performClick()
        compose.onNodeWithText("Mark as not done").performClick()
        compose.onAllNodesWithText("I didn't get it")[0].performClick()
        assertEquals(listOf("v14 true", "v13 false", "v14 lost"), said)
        assertEquals("v14", path.nextToDo("v2")?.videoId)
        assertEquals(null, path.nextToDo("v30"))
    }

    @Test
    fun `the last lesson has no next`() {
        compose.setContent { MorphixTheme { Surface { LessonStrip(path, "v30", onOpen = {}) } } }
        compose.onNodeWithText("This is the last lesson").assertIsDisplayed()
        compose.onNodeWithTag("lesson-next").assertDoesNotExist()
    }

    @Test
    fun `the list opens at the lesson playing, under its topic`() {
        val opened = mutableListOf<String>()
        compose.setContent {
            MorphixTheme {
                Surface {
                    Column {
                        LessonStrip(path, "v14", onOpen = {}, onDone = {}, onNotUnderstood = {})
                        LessonStrip(path, "v13", onOpen = {}, onDone = {}, onNotUnderstood = {})
                        LessonList(path, "v13", onOpen = { opened += it })
                    }
                }
            }
        }
        compose.onNodeWithText("13 of 30 done").assertIsDisplayed()
        compose.onNodeWithText("5. Topic 5").assertIsDisplayed()
        compose.onNodeWithTag("lesson:v13").assertIsDisplayed()
        System.getenv("MORPHIX_PICTURES")?.let { folder ->
            File(folder, "lessons.png").outputStream().use {
                compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
            }
        }
        compose.onNodeWithTag("lesson:v14").performClick()
        assertEquals(listOf("v14"), opened)
    }
}
