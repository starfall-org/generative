package org.starfall.generative.shared.ui.sheets

import androidx.compose.ui.platform.LocalHapticFeedback
import org.starfall.generative.shared.ui.inputs.appHapticFeedback
import org.starfall.generative.shared.ui.layout.ApplySystemBarVisibility
import org.starfall.generative.shared.ui.inputs.InputFocusHost
import android.view.View
import android.view.Window
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.starfall.generative.R
import kotlin.math.hypot
import org.starfall.generative.shared.ui.background.LocalProfileModalImages
import org.starfall.generative.shared.ui.background.ProfileBackground
import org.starfall.generative.shared.ui.theme.LocalAmoledMode
import org.starfall.generative.shared.ui.theme.modalScrimColor
import org.starfall.generative.shared.ui.layout.AmoledBorderEdge
import org.starfall.generative.shared.ui.layout.amoledEdgeBorder
import org.starfall.generative.shared.ui.layout.modalContainerColor
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Material 3 owns the drag anchors, nested scrolling and flings.
 * The dialog supplies modal window behavior around the content-sized scaffold.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    containerBrush: Brush? = null,
    containerOverlay: (DrawScope.() -> Unit)? = null,
    /** Screen-space origin for the selected-model circular reveal. */
    containerBrushRevealOrigin: (() -> Offset?)? = null,
    containerBrushRevealProgress: (() -> Float)? = null,
    containerBrushRetractionProgress: (() -> Float?)? = null,
    navigationBarColor: Color? = null,
    /** Linked sheet pages handle Back in Compose; the dialog handles it for a root sheet. */
    dismissOnBack: Boolean = true,
    contentBehindNavigationBar: Boolean = false,
    /** Initial height for media pickers/editors that request a screen fraction. */
    fixedHeightFraction: Float? = null,
    /** Request the full-height anchor without removing the content-sized anchor. */
    expandOnOpen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
    )
    val scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismissRequest)
    var closing by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    fun finishDismissal() {
        if (!dismissed) {
            dismissed = true
            dismiss()
        }
    }
    fun requestDismissal() {
        if (closing || dismissed) return
        closing = true
        scope.launch {
            try {
                sheetState.hide()
                finishDismissal()
            } finally {
                closing = false
            }
        }
    }
    LaunchedEffect(sheetState) {
        var hasBeenVisible = false
        snapshotFlow { sheetState.currentValue }.collect { value ->
            if (value != SheetValue.Hidden) hasBeenVisible = true
            else if (hasBeenVisible) finishDismissal()
        }
    }

    val density = LocalDensity.current
    var measuredContentHeight by remember { mutableIntStateOf(0) }
    var availableSheetHeight by remember { mutableIntStateOf(0) }
    // A one-pixel gap keeps the native peek anchor valid even for full-height content.
    val peekHeight = with(density) {
        measuredContentHeight.coerceAtLeast(1)
            .coerceAtMost((availableSheetHeight - 1).coerceAtLeast(1)).toDp()
    }
    val latestExpandOnOpen by rememberUpdatedState(expandOnOpen)
    LaunchedEffect(sheetState) {
        snapshotFlow {
            measuredContentHeight > 0 && availableSheetHeight > 0 &&
                (sheetState.hasPartiallyExpandedState ||
                    (measuredContentHeight >= availableSheetHeight - 1 && sheetState.hasExpandedState))
        }.first { it }
        if (!closing && !dismissed) {
            if (latestExpandOnOpen && sheetState.hasExpandedState) sheetState.expand()
            else sheetState.show()
        }
    }
    LaunchedEffect(expandOnOpen, sheetState) {
        if (expandOnOpen) {
            snapshotFlow { sheetState.isVisible && sheetState.hasExpandedState }.first { it }
            if (!closing && !dismissed && sheetState.currentValue != SheetValue.Expanded) {
                sheetState.expand()
            }
        }
    }
    LaunchedEffect(sheetState) {
        var previousContentHeight = 0
        var shouldCollapse = false
        snapshotFlow {
            Triple(measuredContentHeight, sheetState.currentValue, sheetState.hasPartiallyExpandedState)
        }.collect { (height, currentValue, hasPartialAnchor) ->
            // Linked content can shrink before Material updates its anchors.
            if (height > 0 && previousContentHeight > height) shouldCollapse = true
            else if (height > previousContentHeight) shouldCollapse = false
            previousContentHeight = height
            if (shouldCollapse && !latestExpandOnOpen && !closing && !dismissed &&
                currentValue == SheetValue.Expanded && hasPartialAnchor
            ) {
                shouldCollapse = false
                sheetState.partialExpand()
            }
        }
    }
    val amoled = LocalAmoledMode.current
    val sheetImage = LocalProfileModalImages.current.sheet
    val sheetTransparency = LocalProfileModalImages.current.sheetTransparency
    val scrimColor = modalScrimColor(BottomSheetDefaults.ScrimColor)
    val settledBrush = remember { SettledBrush() }
    var containerOriginOnScreen by remember { mutableStateOf(Offset.Zero) }
    val hostContext = LocalContext.current
    val hostConfiguration = LocalConfiguration.current
    val hostResources = LocalResources.current

    val scrimAlpha by animateFloatAsState(
        targetValue = if (sheetState.targetValue == SheetValue.Hidden) 0f else 1f,
        label = "Sheet scrim"
    )
    Dialog(
        onDismissRequest = ::requestDismissal,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = dismissOnBack,
            dismissOnClickOutside = false
        )
    ) {
        // Preserve the application's runtime locale in the separate dialog window.
        CompositionLocalProvider(
            LocalContext provides hostContext,
            LocalConfiguration provides hostConfiguration,
            LocalResources provides hostResources,
            LocalHapticFeedback provides appHapticFeedback()
        ) {
            ConfigureBottomSheetWindow(navigationBarColor ?: containerColor)
            Box(Modifier.fillMaxSize().background(scrimColor.copy(alpha = scrimColor.alpha * scrimAlpha))) {
                BottomSheetScaffold(
                    sheetContent = {
                        InputFocusHost(
                            Modifier.fillMaxSize().testTag("bottom-sheet-window")
                                .then(if (amoled) Modifier.amoledEdgeBorder(
                                    shape, MaterialTheme.colorScheme.outlineVariant, 1.dp, AmoledBorderEdge.Top
                                ) else Modifier)
                        ) {
                            ProfileBackground(
                                sheetImage,
                                Modifier.matchParentSize().layout { measurable, constraints ->
                                    val offset = try { sheetState.requireOffset() } catch (_: IllegalStateException) { 0f }
                                    val visibleHeight = (constraints.maxHeight - offset.toInt())
                                        .coerceIn(0, constraints.maxHeight)
                                    val photo = measurable.measure(
                                        constraints.copy(minHeight = visibleHeight, maxHeight = visibleHeight)
                                    )
                                    layout(constraints.maxWidth, constraints.maxHeight) { photo.placeRelative(0, 0) }
                                },
                                sheetTransparency
                            )
                            Box(Modifier.matchParentSize().onGloballyPositioned {
                                containerOriginOnScreen = it.localToScreen(Offset.Zero)
                            }.drawBehind {
                                if (containerBrush == null) {
                                    settledBrush.brush = null
                                    return@drawBehind
                                }
                                val brushAlpha = sheetDecorationBrushAlpha(sheetImage, sheetTransparency)
                                fun drawTarget() {
                                    drawRect(containerBrush, alpha = brushAlpha)
                                    containerOverlay?.invoke(this)
                                }
                                val localOrigin = containerBrushRevealOrigin?.invoke()?.let {
                                    it - containerOriginOnScreen
                                }
                                val progress = (containerBrushRevealProgress?.invoke() ?: 1f).coerceIn(0f, 1f)
                                val retraction = containerBrushRetractionProgress?.invoke()
                                if (localOrigin != null && retraction != null) {
                                    settledBrush.brush = null
                                    val radius = hypot(size.width, size.height) * retraction.coerceIn(0f, 1f)
                                    clipPath(Path().apply {
                                        addOval(androidx.compose.ui.geometry.Rect(localOrigin, radius))
                                    }) { drawTarget() }
                                } else if (localOrigin == null || progress >= 0.52f) {
                                    drawTarget()
                                    settledBrush.brush = containerBrush
                                } else {
                                    settledBrush.brush?.takeIf { it != containerBrush }?.let {
                                        drawRect(it, alpha = brushAlpha)
                                    }
                                    val radius = 14.dp.toPx() + hypot(size.width, size.height) *
                                        (progress / 0.52f).coerceIn(0f, 1f)
                                    clipPath(Path().apply {
                                        addOval(androidx.compose.ui.geometry.Rect(localOrigin, radius))
                                    }) { drawTarget() }
                                }
                            })
                            Column(
                                Modifier.fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                    .onSizeChanged { measuredContentHeight = it.height }
                                    .then(if (fixedHeightFraction != null)
                                        Modifier.fillMaxHeight(fixedHeightFraction.coerceIn(0f, 1f))
                                    else Modifier)
                                    .then(
                                        if (contentBehindNavigationBar) Modifier
                                        else Modifier.windowInsetsPadding(
                                            WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                                        )
                                    )
                            ) {
                                Box(
                                    Modifier.fillMaxWidth().height(48.dp).testTag("bottom-sheet-drag-handle")
                                        .pointerInput(sheetState) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                // Allow dismissal during entrance before Material settles at a visible anchor.
                                                if (sheetState.currentValue != SheetValue.Hidden || sheetState.targetValue == SheetValue.Hidden) {
                                                    return@awaitEachGesture
                                                }
                                                var distance = 0f
                                                val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
                                                    if (overSlop > 0f) {
                                                        distance = overSlop
                                                        change.consume()
                                                    }
                                                } ?: return@awaitEachGesture
                                                val released = verticalDrag(drag.id) { change ->
                                                    distance += change.positionChange().y
                                                    change.consume()
                                                }
                                                if (released && distance > 0f) {
                                                    requestDismissal()
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) { BottomSheetDefaults.DragHandle() }
                                content()
                            }
                        }
                    },
                    scaffoldState = scaffoldState,
                    modifier = modifier.fillMaxSize()
                        .imePadding()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .onSizeChanged { availableSheetHeight = it.height }
                        .testTag("app-bottom-sheet"),
                    sheetPeekHeight = peekHeight,
                    sheetMaxWidth = Dp.Unspecified,
                    sheetShape = shape,
                    sheetContainerColor = modalContainerColor(containerColor),
                    sheetDragHandle = null,
                    // During entrance, the handle owns cancellation until a visible anchor settles.
                    sheetSwipeEnabled = sheetState.currentValue != SheetValue.Hidden && !closing,
                    containerColor = Color.Transparent,
                    snackbarHost = {}
                ) {
                    val dismissLabel = stringResource(R.string.common_close)
                    Box(Modifier.fillMaxSize().testTag("bottom-sheet-scrim")
                        .semantics { contentDescription = dismissLabel }
                        .clickable(interactionSource = null, indication = null, onClick = ::requestDismissal))
                }
            }
        }
    }
}

/** Max-effort decoration stays above a profile photo without hiding it. */
internal fun sheetDecorationBrushAlpha(photo: String?, transparency: Float): Float =
    if (!photo.isNullOrBlank() && transparency.coerceIn(0f, 1f) < 1f) 0.32f else 1f

/** Plain holder written while drawing; deliberately not snapshot state, so it never triggers redraws. */
private class SettledBrush { var brush: Brush? = null }

// Dialog navigation-bar color/divider setters have no direct replacement on older Android versions.
@Suppress("DEPRECATION")
@Composable
private fun ConfigureBottomSheetWindow(navigationBarColor: Color) {
    var view: View? = LocalView.current
    var window: Window? = null
    while (view != null && window == null) {
        if (view is DialogWindowProvider) window = view.window else view = view.parent as? View
    }
    ApplySystemBarVisibility(window)
    DisposableEffect(window, navigationBarColor) {
        val target = window ?: return@DisposableEffect onDispose { }
        val oldDimAmount = target.attributes.dimAmount
        // The themed scrim is drawn in Compose, including behind the status bar.
        // Avoid a second platform dim layer over the activity.
        target.setDimAmount(0f)
        val oldNavigationBarColor = target.navigationBarColor
        val oldDividerColor = if (android.os.Build.VERSION.SDK_INT >= 28) target.navigationBarDividerColor else null
        val oldContrast = if (android.os.Build.VERSION.SDK_INT >= 29) target.isNavigationBarContrastEnforced else null
        val controller = WindowCompat.getInsetsController(target, target.decorView)
        val oldLightNavigationBars = controller.isAppearanceLightNavigationBars
        val argb = Color.Transparent.toArgb()

        target.navigationBarColor = argb
        if (android.os.Build.VERSION.SDK_INT >= 28) target.navigationBarDividerColor = argb
        if (android.os.Build.VERSION.SDK_INT >= 29) target.isNavigationBarContrastEnforced = false
        controller.isAppearanceLightNavigationBars = navigationBarColor.luminance() > 0.5f

        onDispose {
            target.setDimAmount(oldDimAmount)
            target.navigationBarColor = oldNavigationBarColor
            if (android.os.Build.VERSION.SDK_INT >= 28 && oldDividerColor != null) {
                target.navigationBarDividerColor = oldDividerColor
            }
            if (android.os.Build.VERSION.SDK_INT >= 29 && oldContrast != null) {
                target.isNavigationBarContrastEnforced = oldContrast
            }
            controller.isAppearanceLightNavigationBars = oldLightNavigationBars
        }
    }
}
