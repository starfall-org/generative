package org.starfall.generative.features.machines.shared.ui.terminal

import android.app.Activity
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.starfall.generative.R
import org.starfall.generative.features.machines.shared.logic.TerminalConnection
import org.starfall.generative.features.machines.shared.logic.TerminalFailure
import org.starfall.generative.features.machines.shared.logic.TerminalSessionController
import org.starfall.generative.shared.model.RemoteMachine
import org.starfall.generative.shared.model.remote.RemoteSecretPrompt
import org.starfall.generative.shared.model.remote.RemoteTerminalSession
import org.starfall.generative.shared.model.remote.RuntimeTerminalOwner
import org.starfall.generative.shared.model.remote.RuntimeTerminals
import org.starfall.generative.shared.model.remote.TerminalInputMode
import org.starfall.generative.database.preferences.REMOTE_TERMINAL_FONT_SIZE_KEY
import org.starfall.generative.database.preferences.REMOTE_TERMINAL_FORCE_MOUSE_KEY
import org.starfall.generative.database.preferences.RemoteTerminalPreferenceStore
import org.starfall.generative.database.preferences.remoteTerminalImePreferenceKey
import org.starfall.generative.database.preferences.remoteTerminalInputModePreferenceKey
import org.starfall.generative.database.preferences.remoteTerminalInputPreferences
import org.starfall.generative.shared.subfeatures.terminal.RemoteTerminalBridge
import org.starfall.generative.shared.subfeatures.terminal.TerminalSlot
import org.starfall.generative.shared.ui.screens.LocalScreenTransitionActive

@Composable
internal fun RemoteTerminalScreen(
    machine: RemoteMachine,
    openTerminal: suspend (RemoteMachine, RemoteSecretPrompt?) -> RemoteTerminalSession,
    disconnect: (String) -> Unit,
    onDismiss: () -> Unit
) = TerminalScreen(
    targetId = machine.id,
    targetLabel = "${machine.username.ifBlank { "?" }}@${machine.displayHost}",
    connection = TerminalConnection.Machine(
        open = { askSecret -> openTerminal(machine, askSecret) },
        disconnect = { disconnect(machine.id) },
    ),
    onDismiss = onDismiss,
)

@Composable
internal fun RemoteTerminalScreen(
    targetId: String,
    targetLabel: String,
    owner: RuntimeTerminalOwner,
    loadRuntime: suspend () -> RuntimeTerminals,
    onDismiss: () -> Unit,
) = TerminalScreen(targetId, targetLabel, TerminalConnection.Runtime(owner, loadRuntime), onDismiss)

@Composable
private fun TerminalScreen(
    targetId: String,
    targetLabel: String,
    connection: TerminalConnection,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val terminalStore = remember(context) { RemoteTerminalPreferenceStore.getInstance(context) }
    val terminalPrefs by terminalStore.data.collectAsState(initial = null)
    val latestConnection by rememberUpdatedState(connection)
    val controller = remember(targetId, context) {
        TerminalSessionController(scope, targetId, { latestConnection }) {
            val preferences = terminalStore.snapshot()
            val inputPreferences = preferences.remoteTerminalInputPreferences(targetId)
            RemoteTerminalBridge(context.applicationContext, inputPreferences.mode, hostWindow = (context as? Activity)?.window)
                .also {
                    it.updateImeEnabled(inputPreferences.imeEnabled)
                    it.forceMouse = preferences[booleanPreferencesKey(REMOTE_TERMINAL_FORCE_MOUSE_KEY)] ?: false
                }
        }
    }
    val terminal by controller.state.collectAsState()
    val terminalSlots = terminal.sessions.slots
    val activeTerminalId = terminal.sessions.activeId
    val error = when (val failure = terminal.failure) {
        null -> null
        TerminalFailure.ConnectionLost -> stringResource(R.string.remote_server_terminal_connection_lost)
        TerminalFailure.Unavailable -> stringResource(R.string.runtime_terminal_unavailable)
        TerminalFailure.RuntimeAction -> stringResource(R.string.runtime_terminal_action_failed)
        is TerminalFailure.MachineConnection -> failure.message ?: stringResource(R.string.connection_failed)
    }
    // Null means "follow the layout": open on wide screens, collapsed on narrow ones.
    var drawerExpanded by remember(targetId) { mutableStateOf<Boolean?>(null) }
    val sessionsDrawerOpen = drawerExpanded ?: (LocalConfiguration.current.screenWidthDp >= 720)
    var fontDp by remember { mutableIntStateOf(14) }
    var fontLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(terminalPrefs) {
        if (!fontLoaded) terminalPrefs?.let { preferences ->
            fontDp = (preferences[intPreferencesKey(REMOTE_TERMINAL_FONT_SIZE_KEY)] ?: 14)
                .coerceIn(MIN_TERMINAL_FONT_DP, MAX_TERMINAL_FONT_DP)
            fontLoaded = true
        }
    }
    val textSizePx = (fontDp * density).toInt()
    val activeSlot = terminalSlots.firstOrNull { it.terminal.id == activeTerminalId }
    val activeBridge = activeSlot?.bridge
    val terminalBackground = MaterialTheme.colorScheme.background
    val terminalForeground = MaterialTheme.colorScheme.onBackground
    val terminalBackgroundArgb = terminalBackground.toArgb()
    val terminalForegroundArgb = terminalForeground.toArgb()

    fun setFontDp(value: Int) {
        fontDp = value.coerceIn(MIN_TERMINAL_FONT_DP, MAX_TERMINAL_FONT_DP)
        val size = fontDp
        terminalStore.update { it[intPreferencesKey(REMOTE_TERMINAL_FONT_SIZE_KEY)] = size }
    }

    val navigateBack = {
        controller.cancelPending()
        onDismiss()
    }
    BackHandler(enabled = LocalScreenTransitionActive.current) { navigateBack() }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    // Pinch zoom callbacks belong to this composition, so (re)bind them on every entry.
    DisposableEffect(terminalSlots) {
        terminalSlots.forEach { slot ->
            slot.bridge.onZoomStep = { increase -> setFontDp(fontDp + if (increase) 1 else -1) }
        }
        onDispose { terminalSlots.forEach { it.bridge.onZoomStep = {} } }
    }
    LaunchedEffect(controller, terminalPrefs != null) {
        if (terminalPrefs != null) controller.start()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        controller.resume()
        activeBridge?.focusTerminalView()
    }
    // Keep IME/keyboard focus on the session the user is looking at.
    LaunchedEffect(activeBridge) {
        activeBridge?.focusTerminalView()
    }

    RemoteTerminalContent(
        sessionRows = terminal.rows.map { row ->
            row.copy(subtitle = row.subtitle ?: targetLabel)
        },
        runtime = controller.canRefresh,
        terminalSlots = terminalSlots,
        activeTerminalId = activeTerminalId,
        activeBridge = activeBridge,
        connecting = terminal.connecting,
        error = error,
        secretRequestVisible = terminal.secretRequest != null,
        textSizePx = textSizePx,
        terminalBackground = terminalBackground,
        terminalForeground = terminalForeground,
        terminalBackgroundArgb = terminalBackgroundArgb,
        terminalForegroundArgb = terminalForegroundArgb,
        sessionsDrawerOpen = sessionsDrawerOpen,
        onToggleSessions = { drawerExpanded = !sessionsDrawerOpen },
        onBack = navigateBack,
        onDisconnect = {
            controller.disconnect()
            onDismiss()
        },
        onInputModeChange = { mode ->
            updateRemoteTerminalInputMode(
                mode = mode,
                activeBridge = activeBridge,
                terminalSlots = terminalSlots,
                terminalPrefs = terminalPrefs,
                machineId = targetId,
                terminalStore = terminalStore
            )
        },
        onToggleIme = {
            toggleRemoteTerminalIme(activeBridge, terminalSlots, targetId, terminalStore)
        },
        onToggleForceMouse = {
            toggleRemoteTerminalForceMouse(activeBridge, terminalSlots, terminalStore)
        },
        onOpenTerminal = controller::newSession,
        onRetry = controller::retry,
        onSelect = { row ->
            controller.select(row.id)
            if (row.id == activeTerminalId) activeBridge?.focusTerminalView()
        },
        onClose = { row -> controller.closeSession(row.id) },
        onNew = controller::newSession,
        onRefresh = if (controller.canRefresh) controller::refresh else null,
    )

    terminal.secretRequest?.let { pending ->
        var passwordInput by remember(pending) { mutableStateOf("") }
        var showPromptPassword by remember(pending) { mutableStateOf(false) }
        RemoteTerminalSecretDialog(
            pending = pending,
            passwordInput = passwordInput,
            onPasswordInputChange = { passwordInput = it },
            showPromptPassword = showPromptPassword,
            onTogglePromptPassword = { showPromptPassword = !showPromptPassword },
            onDismiss = navigateBack
        )
    }
}

private fun updateRemoteTerminalInputMode(
    mode: TerminalInputMode,
    activeBridge: RemoteTerminalBridge?,
    terminalSlots: List<TerminalSlot>,
    terminalPrefs: Preferences?,
    machineId: String,
    terminalStore: RemoteTerminalPreferenceStore
) {
    if (activeBridge == null) return
    val localImeEnabled = mode.usesLocalInput &&
        terminalPrefs?.get(booleanPreferencesKey(remoteTerminalImePreferenceKey(machineId))) != false
    terminalSlots.forEach { slot ->
        slot.bridge.setInputMode(mode)
        slot.bridge.updateImeEnabled(localImeEnabled)
    }
    terminalStore.update { it[stringPreferencesKey(remoteTerminalInputModePreferenceKey(machineId))] = mode.name }
}

private fun toggleRemoteTerminalIme(
    activeBridge: RemoteTerminalBridge?,
    terminalSlots: List<TerminalSlot>,
    machineId: String,
    terminalStore: RemoteTerminalPreferenceStore
) {
    activeBridge?.takeIf { it.inputMode.usesLocalInput }?.let { bridge ->
        val enabled = !bridge.imeEnabled
        terminalSlots.forEach { it.bridge.updateImeEnabled(enabled) }
        terminalStore.update { it[booleanPreferencesKey(remoteTerminalImePreferenceKey(machineId))] = enabled }
    }
}

private fun toggleRemoteTerminalForceMouse(
    activeBridge: RemoteTerminalBridge?,
    terminalSlots: List<TerminalSlot>,
    terminalStore: RemoteTerminalPreferenceStore
) {
    activeBridge?.let { bridge ->
        val enabled = !bridge.forceMouse
        terminalSlots.forEach { slot -> slot.bridge.forceMouse = enabled }
        terminalStore.update { it[booleanPreferencesKey(REMOTE_TERMINAL_FORCE_MOUSE_KEY)] = enabled }
    }
}
