package com.morphix.layouts

import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class LayoutsContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show() = compose.setContent {
        MorphixTheme {
            Surface {
                LayoutsContent(
                    rows = listOf(
                        LayoutRow("a", "Focus", 0, inUse = false, readable = true),
                        LayoutRow("b", "Weekend", 0, inUse = true, readable = true),
                        LayoutRow("c", "Very old", 0, inUse = false, readable = false),
                    ),
                    problem = null,
                    exists = { it == "Focus" },
                    onSave = { calls += "save $it" },
                    onPreview = { calls += "preview $it" },
                    onRename = { id, name -> calls += "rename $id $name" },
                    onDelete = { calls += "delete $it" },
                )
            }
        }
    }

    @Test
    fun `only a readable layout that is not in use can be previewed`() {
        show()
        assertEquals(1, compose.onAllNodesWithText("Preview").fetchSemanticsNodes().size)
        compose.onNodeWithText("Preview").performClick()
        assertEquals(listOf("preview a"), calls)
    }

    @Test
    fun `saving says when it replaces a layout`() {
        // The dialog itself is not opened here: under Robolectric a text field in one never comes to rest.
        val taken: (String) -> Boolean = { it.trim() == "Focus" }
        assertEquals("Replace" to "Replaces the layout saved as Focus.", saveChoice(" Focus ", taken))
        assertEquals("Save" to null, saveChoice("New", taken))
    }

    @Test
    fun `deleting asks first`() {
        show()
        compose.onNodeWithContentDescription("Options for Focus").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("layout-delete-confirm").performClick()
        assertEquals(listOf("delete a"), calls)
    }
}
