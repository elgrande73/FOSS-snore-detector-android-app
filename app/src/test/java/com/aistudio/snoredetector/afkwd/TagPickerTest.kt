package com.aistudio.snoredetector.afkwd

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.aistudio.snoredetector.afkwd.data.NightTags
import com.aistudio.snoredetector.afkwd.ui.TagPicker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The content of the tag dialog, at the largest font on a narrow phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h2000dp-mdpi")
class TagPickerTest {
    @get:Rule
    val compose = createComposeRule()

    private var selected by mutableStateOf(emptySet<String>())

    @Before
    fun largestFont() = RuntimeEnvironment.setFontScale(2f)

    @After
    fun normalFont() = RuntimeEnvironment.setFontScale(1f)

    @Test
    fun tagsCanBeChosenAndFitTheScreen() {
        val offered = SUGGESTED
        compose.setContent { TagPicker(offered, selected, { selected = it }, typed = "", onTypedChange = {}) }

        offered.forEach { tag ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(tag, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val layout = layouts.single()
            assertTrue(tag, layout.multiParagraph.height <= layout.size.height + 1)
            compose.onNodeWithText(tag).performClick()
        }
        assertEquals(offered.toSet(), selected)

        compose.onNodeWithText(offered[0]).performClick()
        assertEquals(offered.drop(1).toSet(), selected)
    }

    private companion object {
        val SUGGESTED = NightTags.SUGGESTED
    }
}
