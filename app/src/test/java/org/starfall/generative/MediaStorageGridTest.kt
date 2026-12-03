package org.starfall.generative

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Assert.assertTrue
import org.starfall.generative.features.home.drawer.ui.DrawerQuickShortcuts
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.features.storage.ui.MediaStorageGrid
import org.starfall.generative.shared.subfeatures.media.logic.ToolFiles
import org.starfall.generative.shared.ui.theme.GenerativeTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi", application = LibraryTestApplication::class)
class MediaStorageGridTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun drawerMediaExpandsInlineAndShowsOnlyMediaFiles() {
        temporary.newFile("portrait.png")
        temporary.newFile("clip.mp4")
        temporary.newFile("song.mp3")
        temporary.newFile("notes.txt")
        val nested = temporary.newFolder("subfolder")
        java.io.File(nested, "nested-photo.png").writeText("image")
        java.io.File(nested, "nested-audio.mp3").writeText("audio")

        val store = ToolFiles(temporary.root)
        compose.setContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                DrawerQuickShortcuts(mediaContent = { MediaStorageGrid(store) })
            }
        }

        compose.onNodeWithTag("media-storage-grid").assertDoesNotExist()
        compose.onNodeWithTag("drawer_media_card").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-storage-file_clip.mp4")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("media-storage-grid").assertExists()
        compose.onNodeWithTag("media-storage-file_portrait.png").assertExists()
        compose.onNodeWithTag("media-storage-file_song.mp3").assertExists()
        compose.onNodeWithTag("media-storage-file_notes.txt").assertDoesNotExist()
        compose.onNodeWithTag("media-storage-file_nested-photo.png").assertExists()
        compose.onNodeWithTag("media-storage-file_nested-audio.mp3").assertExists()
        compose.onNodeWithText("subfolder").assertDoesNotExist()

        compose.onNodeWithTag("media-storage-search").assertDoesNotExist()
        compose.onNodeWithText("Media").assertIsDisplayed()
        compose.onNodeWithTag("app-bottom-sheet").assertDoesNotExist()
        compose.onNodeWithTag("media-storage-file_clip.mp4").assertExists()
        compose.onNodeWithTag("media-storage-file_portrait.png").assertExists()
        compose.onNodeWithTag("media-storage-file_song.mp3").assertExists()
        compose.onNodeWithTag("drawer_media_card").performClick()
        compose.onNodeWithTag("media-storage-grid").assertDoesNotExist()
    }

    @Test
    fun mediaGridIsLimitedToThreeRowsAndScrollsToRemainingFiles() {
        repeat(30) { index ->
            temporary.newFile("photo-$index.png").setLastModified(1000L + index * 1000L)
        }
        val store = ToolFiles(temporary.root)
        compose.setContent {
            GenerativeTheme(darkTheme = false, amoledMode = false) {
                DrawerQuickShortcuts(mediaContent = { MediaStorageGrid(store) })
            }
        }
        compose.onNodeWithTag("drawer_media_card").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("media-storage-file_photo-29.png").fetchSemanticsNodes().isNotEmpty()
        }
        val grid = compose.onNodeWithTag("media-storage-grid")
        val bounds = grid.fetchSemanticsNode().boundsInRoot
        val tile = compose.onNodeWithTag("media-storage-file_photo-29.png").fetchSemanticsNode().boundsInRoot
        assertTrue("Grid should show about three rows", bounds.height in (tile.height * 3)..(tile.height * 3.2f))
        grid.performScrollToNode(hasTestTag("media-storage-file_photo-0.png"))
        compose.onNodeWithTag("media-storage-file_photo-0.png").assertIsDisplayed()
        assertTrue(grid.fetchSemanticsNode().boundsInRoot.height == bounds.height)
        compose.onNodeWithTag("drawer_media_card").assertIsDisplayed()
    }
}
