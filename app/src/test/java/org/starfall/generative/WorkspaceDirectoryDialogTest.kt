package org.starfall.generative

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.home.drawer.ui.WorkspaceDirectoryDialog
import org.starfall.generative.features.home.shared.model.WorkspaceDirectory
import org.starfall.generative.features.home.shared.model.WorkspaceDirectoryListing
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w420dp-h900dp-xhdpi", application = LibraryTestApplication::class)
class WorkspaceDirectoryDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editingListsSiblingsThenLoadsChildrenOfEachSelection() {
        val requests = mutableListOf<String?>()
        var saved: String? = null
        compose.setContent {
            GenerativeTheme(themeMode = "LIGHT", amoledMode = false, dynamicColor = false) {
                WorkspaceDirectoryDialog(
                    initialDirectory = "/work/old",
                    loadDirectories = { path ->
                        requests += path
                        val children = when (path) {
                            "/work" -> listOf(WorkspaceDirectory("old", "/work/old"), WorkspaceDirectory("new", "/work/new"))
                            "/work/new" -> listOf(WorkspaceDirectory("child", "/work/new/child"))
                            "/work/new/child" -> emptyList()
                            else -> error("Unexpected directory $path")
                        }
                        WorkspaceDirectoryListing(checkNotNull(path), children)
                    },
                    unavailableMessage = "",
                    confirmEnabled = true,
                    onConfirm = { saved = it },
                    onDismiss = {},
                )
            }
        }

        val field = compose.onNodeWithTag("workspace-directory")
        field.assertTextContains("/work/old").performClick()
        compose.onNodeWithText("new").performClick()
        field.assertTextContains("/work/new")
        compose.onNodeWithText("child").performClick()
        field.assertTextContains("/work/new/child").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.runOnIdle {
            assertEquals(listOf("/work", "/work/new", "/work/new/child"), requests)
            assertEquals("/work/new/child", saved)
        }
    }
}
