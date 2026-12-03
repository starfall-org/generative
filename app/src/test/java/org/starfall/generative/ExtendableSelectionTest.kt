package org.starfall.generative

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.shared.ui.icons.Icons
import org.starfall.generative.shared.ui.layout.ExtendableSelection
import org.starfall.generative.shared.ui.layout.ExtendableSelectionItem
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class ExtendableSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedItemIsVisibleOnOpenAndSelectingClosesTheList() {
        var selected by mutableStateOf(25)
        var expanded by mutableStateOf(false)
        compose.setContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                Column {
                    ExtendableSelection(
                        title = "Selection",
                        placeholder = "Choose",
                        icon = Icons.Outlined.Computer,
                        items = (0..29).map {
                            ExtendableSelectionItem(
                                key = it.toString(),
                                value = it,
                                title = "Option $it",
                                icon = Icons.Outlined.Computer,
                                testTag = "option-$it"
                            )
                        },
                        selectedKey = selected.toString(),
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                        onSelect = { selected = it },
                        shape = RoundedCornerShape(16.dp),
                        headerTag = "selection-header",
                        listMaxHeight = 180.dp
                    )
                }
            }
        }
        compose.onNodeWithText("Option 25").assertIsDisplayed()
        compose.onNodeWithTag("option-25").assertDoesNotExist()
        compose.onNodeWithTag("selection-header").performClick()
        compose.onNodeWithTag("option-25").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("option-0").assertDoesNotExist()
        compose.onNodeWithTag("option-26").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(26, selected) }
        compose.onNodeWithTag("option-26").assertDoesNotExist()
        compose.onNodeWithText("Option 26").assertIsDisplayed()
        compose.onNodeWithTag("selection-header").performClick()
        compose.onNodeWithTag("option-26").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("app-bottom-sheet").assertDoesNotExist()
    }
}
