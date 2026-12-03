package org.starfall.generative

import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.features.home.drawer.ui.ConversationSideDrawer
import org.starfall.generative.features.serverconnection.logic.runtimeDisplayName
import org.starfall.generative.shared.model.SidebarOrganization
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w420dp-h900dp-xhdpi", application = LibraryTestApplication::class)
class ConversationDrawerProjectActionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun remoteRuntimeShowsItsTitleTerminalAndEditableWorkspaceInPlaceOfMedia() {
        var profile by mutableStateOf(ServerConnectionProfile("server", "My runtime", "https://example.com", "", "client", "server", true))
        var terminalOpened = 0
        var remote by mutableStateOf(false)
        var directory by mutableStateOf<String?>(null)
        var opened = 0
        compose.setContent {
            GenerativeTheme(themeMode = "LIGHT", amoledMode = false, dynamicColor = false) {
                ConversationSideDrawer(
                    conversations = emptyList(), currentConversationId = null, isOpen = true,
                    organization = SidebarOrganization(), onUpdateOrganization = {}, onDeleteConversations = {},
                    onSelectConversation = {}, onNewChat = {}, onRenameConversation = { _, _ -> },
                    onDeleteConversation = {}, onNavigateToSettings = {}, onCloseDrawer = {},
                    serverProfiles = listOf(profile), remoteEnabled = remote, remoteConnectionId = profile.id.takeIf { remote },
                    workspaceDirectory = directory, onOpenWorkspace = { opened++ },
                    runtimeTitle = profile.runtimeDisplayName,
                    onOpenRuntimeTerminal = { terminalOpened++ },
                )
            }
        }
        val header = compose.onNodeWithTag("conversation_drawer_app_bar_toggle")
        header.assertTextEquals("Generative")
        compose.onNodeWithTag("drawer_media_card").assertExists()
        compose.onNodeWithTag("drawer_terminal_card").assertDoesNotExist()
        compose.runOnIdle { remote = true }
        header.assertTextEquals("My runtime")
        compose.onNodeWithTag("drawer_media_card").assertDoesNotExist()
        compose.onNodeWithTag("drawer_instructions_header").assertDoesNotExist()
        header.performClick()
        val instructions = compose.onNodeWithTag("drawer_instructions_header").fetchSemanticsNode().boundsInRoot
        val terminal = compose.onNodeWithTag("drawer_terminal_card").fetchSemanticsNode().boundsInRoot
        val workspace = compose.onNodeWithTag("drawer_workspace_card").fetchSemanticsNode().boundsInRoot
        assertTrue(instructions.top < terminal.top && terminal.top < workspace.top)
        compose.onNodeWithTag("drawer_remote_selected_machine").assertDoesNotExist()
        header.performClick()
        compose.onNodeWithTag("drawer_instructions_header").assertDoesNotExist()
        compose.onNodeWithText("Terminal").performClick()
        compose.runOnIdle {
            assertEquals(1, terminalOpened)
            profile = profile.copy(name = "My OpenCode profile", transport = "opencode")
        }
        header.assertTextEquals("OpenCode")
        compose.onNodeWithText("Open Workspace").performClick()
        compose.runOnIdle {
            assertEquals(1, opened)
            directory = "/work/project"
        }
        compose.onNodeWithText("Workspace").performTouchInput { longClick() }
        compose.onNodeWithText("Edit").performClick()
        compose.runOnIdle { assertEquals(2, opened) }
    }

    @Test fun projectActionReplacesFolderCreationWhenProvidedByHost() {
        var opened = 0
        compose.setContent {
            GenerativeTheme(themeMode = "LIGHT", amoledMode = false, dynamicColor = false) {
                ConversationSideDrawer(
                    conversations = emptyList(), currentConversationId = null, isOpen = true,
                    organization = SidebarOrganization(), onUpdateOrganization = {}, onDeleteConversations = {},
                    onSelectConversation = {}, onNewChat = {}, onRenameConversation = { _, _ -> },
                    onDeleteConversation = {}, onNavigateToSettings = {}, onCloseDrawer = {},
                    onOpenProject = { opened++ },
                )
            }
        }
        compose.onNodeWithTag("conversation_drawer_list").performTouchInput {
            longClick(Offset(center.x, height * 0.85f))
        }
        compose.onNodeWithContentDescription("Open project").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }
}
