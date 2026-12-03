package org.starfall.generative.shared.ui.layout

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import org.starfall.generative.shared.ui.theme.LocalAmoledMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Use Scaffold's safe layout padding as scroll CONTENT padding, rather than clipping the
 * scrolling viewport to it. Items can travel behind the system bars and app bar, while
 * the first and last items still settle outside the gesture/tappable system areas.
 */
@Composable
fun scrollableScaffoldPadding(
    scaffoldPadding: PaddingValues,
    horizontal: Dp = 0.dp,
    top: Dp = 0.dp,
    bottom: Dp = 0.dp
): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = scaffoldPadding.calculateStartPadding(direction) + horizontal,
        top = scaffoldPadding.calculateTopPadding() + top,
        end = scaffoldPadding.calculateEndPadding(direction) + horizontal,
        bottom = scaffoldPadding.calculateBottomPadding() + bottom
    )
}

/**
 * AppBars (other than the standalone ChatAppBar) follow Appearance > Component transparency.
 * The color is applied only to the bar surface, not its text, icons, or the screen below it.
 */
internal fun appBarSurfaceColor(surface: Color, transparency: Float, amoled: Boolean): Color =
    if (amoled) Color.Transparent else surface.itemFill(transparency)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun fadingAppBarSurface(): Modifier {
    return Modifier.fadingBarSurface(appBarSurfaceColor(
        MaterialTheme.colorScheme.surface,
        LocalItemTransparency.current,
        LocalAmoledMode.current
    ))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun edgeToEdgeTopAppBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = Color.Transparent,
    scrolledContainerColor = Color.Transparent
)

/** A single app-bar surface including any pinned secondary controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppBarSurface(
    secondaryContent: (@Composable () -> Unit)? = null,
    toolbar: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
    val border = if (secondaryContent != null) appearanceContainerBorder() else null
    val surface = if (secondaryContent != null) Modifier.clip(shape) else Modifier
    val outline = if (border != null) {
        Modifier.amoledEdgeBorder(shape, MaterialTheme.colorScheme.outlineVariant, border.width, AmoledBorderEdge.Bottom)
    } else Modifier
    Column(Modifier.fillMaxWidth().then(surface).then(fadingAppBarSurface()).then(outline)) {
        toolbar()
        if (secondaryContent != null) {
            Box(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    // Keep the selected-tab indicator separate from the outer AMOLED outline.
                    .padding(bottom = if (border != null) 4.dp else 0.dp)
            ) {
                secondaryContent()
            }
        }
    }
}
