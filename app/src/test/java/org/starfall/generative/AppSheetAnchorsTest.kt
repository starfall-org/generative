package org.starfall.generative

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.starfall.generative.shared.ui.sheets.BottomSheet

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp-xhdpi")
class AppSheetAnchorsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun downwardDragFromContentHeightDismissesAfterRelease() {
        checkDownwardDismissal(fullHeight = false)
    }

    @Test
    fun downwardDragFromFullHeightDismissesAfterRelease() {
        checkDownwardDismissal(fullHeight = true)
    }

    @Test
    fun downwardDragThroughListAtStartDismissesAfterRelease() {
        checkDownwardDismissal(fullHeight = false, throughList = true)
    }

    @Test
    fun draggingDownDuringEntranceStillDismissesExactlyOnce() {
        var dismissals = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = { dismissals++ }) {
                    Spacer(Modifier.height(320.dp))
                }
            }
        }
        val handle = compose.onNodeWithTag("bottom-sheet-drag-handle")
        val screenHeightPx = with(compose.density) { 800.dp.toPx() }
        val visibleDistance = with(compose.density) { 112.dp.toPx() }
        // Start during entrance, once the handle and the end of the swipe are on screen.
        var frames = 0
        while (with(compose.density) { handle.getUnclippedBoundsInRoot().top.toPx() } >=
            screenHeightPx - visibleDistance && frames++ < 120
        ) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertTrue("The handle must be reachable during entrance", frames < 120)
        assertEquals(0, dismissals)
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, 64.dp.toPx()), delayMillis = 200)
            up()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Interrupted entrance must still dismiss once", 1, dismissals) }
    }

    private fun checkDownwardDismissal(fullHeight: Boolean, throughList: Boolean = false) {
        var dismissals = 0
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = { dismissals++ }) {
                    when {
                        throughList -> LazyColumn(Modifier.fillMaxWidth().height(320.dp).testTag("dismiss-list")) {
                            items(60) { Text("Row $it", Modifier.fillMaxWidth().height(48.dp)) }
                        }
                        fullHeight -> Box(Modifier.fillMaxSize())
                        else -> Text("Short sheet")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals("Entrance must not dismiss the sheet", 0, dismissals)
        val sheet = compose.onNodeWithTag("bottom-sheet-window")
        val height = sheet.fetchSemanticsNode().boundsInRoot.height
        compose.onNodeWithTag(if (throughList) "dismiss-list" else "bottom-sheet-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(0f, height * 0.8f), delayMillis = 1000)
            moveBy(Offset.Zero, delayMillis = 200)
            up()
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("A downward drag must dismiss once", 1, dismissals) }
    }

    @Test
    fun longContentOpensFullyBelowStatusBarWithoutHalfScreenStop() {
        var statusInset = 0f
        compose.setContent {
            val inset = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
            SideEffect { statusInset = inset }
            MaterialTheme {
                BottomSheet(onDismissRequest = {}) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.waitForIdle()

        val initialTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("bottom-sheet-drag-handle").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val afterSwipeTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        val initialPx = with(compose.density) { initialTop.toPx() }
        val afterPx = with(compose.density) { afterSwipeTop.toPx() }
        assertTrue("Long content should start at the maximum sheet height", initialPx <= statusInset + 8f)
        assertTrue("The expanded stop remains below the status bar", afterPx >= statusInset - 2f)
        assertTrue("No separate 50% stop for long content", kotlin.math.abs(afterPx - initialPx) < 12f)
    }

    @Test
    fun shortContentKeepsContentSizedAndFullHeightStops() {
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = {}) { Text("Short sheet") }
            }
        }
        compose.waitForIdle()
        val partialTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("bottom-sheet-drag-handle").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val expandedTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        assertTrue("Short content should start below half screen rather than at 50%",
            with(compose.density) { partialTop.toPx() } > 450f)
        assertTrue("Short content must still have a full-height stop", expandedTop < partialTop)
    }

    @Test
    fun mediumContentOpensAboveHalfAtItsMeasuredHeight() {
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = {}) {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(490.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        val defaultTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        val topPx = with(compose.density) { defaultTop.toPx() }
        assertTrue("490dp of content must not be clipped to a 50% peek (top=$topPx)",
            topPx < with(compose.density) { 390.dp.toPx() })
        assertTrue("Medium content should still leave room for full-height expansion", topPx > 100f)
        compose.onNodeWithTag("bottom-sheet-drag-handle").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val fullTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        assertTrue("Medium content must still expand to maximum", fullTop < defaultTop)
    }

    @Test
    fun fixedFractionSheetsCanExpandBeyondTheirInitialHeight() {
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = {}, fixedHeightFraction = 0.82f) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.waitForIdle()
        val partialTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("bottom-sheet-drag-handle").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val expandedTop = compose.onNodeWithTag("bottom-sheet-window")
            .getUnclippedBoundsInRoot().top
        assertTrue("Fixed-fraction sheets retain the full-height anchor", expandedTop < partialTop)
    }
    @Test
    fun expandedPresentationCanCollapseToItsContentSizedAnchor() {
        var dismissals = 0
        compose.setContent {
            MaterialTheme {
                BottomSheet(onDismissRequest = { dismissals++ }, expandOnOpen = true,
                    fixedHeightFraction = 0.7f) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        compose.waitForIdle()
        val sheet = compose.onNodeWithTag("bottom-sheet-window")
        val handle = compose.onNodeWithTag("bottom-sheet-drag-handle")
        val expandedTop = sheet.getUnclippedBoundsInRoot().top
        val distance = sheet.fetchSemanticsNode().boundsInRoot.height * 0.3f
        handle.performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(0f, distance / 8), delayMillis = 80) }
            moveBy(Offset.Zero, delayMillis = 200)
            up()
        }
        compose.waitForIdle()
        val partialTop = sheet.getUnclippedBoundsInRoot().top
        assertTrue("Expanded sheets can return to the content-sized anchor", partialTop > expandedTop)
        assertEquals("Collapsing must not dismiss the sheet", 0, dismissals)
        handle.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(expandedTop.value, sheet.getUnclippedBoundsInRoot().top.value, 2f)
    }
}
