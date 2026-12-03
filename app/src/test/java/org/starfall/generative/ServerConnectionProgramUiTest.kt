package org.starfall.generative

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.database.repositories.ServerConnectionProfile
import org.starfall.generative.features.serverconnection.ui.ServerRuntimeEditor
import org.starfall.generative.integrations.generativeserver.GenerativeServerTransport

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class ServerConnectionProgramUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun transportChoiceAppearsOnlyForGenerativeServer() {
        compose.setContent {
            MaterialTheme {
                ServerRuntimeEditor(
                    profile = null, machines = emptyList(), busy = false, repairing = false,
                    onBack = {}, onSave = {}, error = null,
                )
            }
        }
        compose.onNodeWithText("Pairing protocol").assertExists()
        compose.onNodeWithText("Transport protocol").assertExists()
        compose.onNodeWithText("WS").assertExists()
        compose.onNodeWithText("HTTP").performClick()
        compose.onNodeWithText("SSH").performClick()
        compose.onNodeWithText("stdio").assertExists().performClick()
        compose.onNodeWithText("TCP").performClick()
        compose.onNodeWithText("TCP address (host:port)").assertExists()
        compose.onNodeWithText("Use local Model Providers in this server").assertIsOff().performScrollTo().performClick().assertIsOn()
        compose.onNodeWithText("Use local MCP Connectors in this server").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("Generative Server").performScrollTo().performClick()
        compose.onNodeWithText("OpenCode").performClick()
        compose.onNodeWithText("Pairing protocol").assertDoesNotExist()
        compose.onNodeWithText("Transport protocol").assertDoesNotExist()
        compose.onNodeWithText("Use local Model Providers in this server").assertDoesNotExist()
        compose.onNodeWithText("Use local MCP Connectors in this server").assertDoesNotExist()
        compose.onNodeWithText("Use a pairing URL").assertDoesNotExist()
        compose.onNodeWithText("Use username and password").assertExists()
        compose.onNodeWithText("OpenCode").performClick()
        compose.onNodeWithText("Generative Server").performClick()
        compose.onNodeWithText("Pairing protocol").assertExists()
        compose.onNodeWithText("Use local Model Providers in this server").assertExists()
    }

    @Test fun existingHttpProfileCanSwitchToWebSocketWithoutPairingAgain() {
        val profile = ServerConnectionProfile("work", "Work", "https://example.com/", "pin", "client", "server", false)
        var transport: GenerativeServerTransport? = null
        compose.setContent {
            MaterialTheme {
                ServerRuntimeEditor(profile, emptyList(), false, false, {}, { transport = it.dataTransport }, null)
            }
        }
        compose.onNodeWithText("Transport protocol").performScrollTo().performClick()
        compose.onNodeWithText("WS").performClick()
        compose.onNodeWithContentDescription("Save").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(GenerativeServerTransport.WS, transport) }
    }

    @Test fun savedOpenCodeUsesItsExistingEndpointWhenUpdatingAccess() {
        val profile = ServerConnectionProfile(
            id = "work", name = "Work", endpoint = "https://example.com/", pin = "",
            clientId = "opencode", serverId = "work", selected = false, transport = "opencode",
        )
        var savedEndpoint: String? = null
        compose.setContent {
            MaterialTheme {
                ServerRuntimeEditor(
                    profile = profile, machines = emptyList(), busy = false, repairing = false,
                    onBack = {},
                    onSave = { savedEndpoint = it.endpoint },
                    error = null,
                    catalogContent = { Text("Catalog shortcut") },
                )
            }
        }

        compose.onNodeWithText(profile.endpoint).assertExists()
        compose.onNodeWithText("Server Program").assertDoesNotExist()
        compose.onNodeWithText("Server URL").assertDoesNotExist()
        compose.onNodeWithText("Catalog shortcut").assertExists()
        compose.onNodeWithContentDescription("Save").assertIsEnabled()

        compose.onNodeWithText("Use username and password").performClick()
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("new-password")
        compose.onNodeWithText("Catalog shortcut").assertDoesNotExist()
        compose.onNodeWithContentDescription("Save").performClick()
        compose.runOnIdle { assertEquals(profile.endpoint, savedEndpoint) }
    }
}
