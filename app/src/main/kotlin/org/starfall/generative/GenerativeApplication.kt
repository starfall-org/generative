package org.starfall.generative

import org.starfall.generative.shared.state.preferences.ApplicationPreferencesOwner
import org.starfall.generative.shared.state.preferences.StringPreferences
import org.starfall.generative.database.preferences.MigratedStringPreferences
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.starfall.generative.appwiring.AppContainer
import org.starfall.generative.database.room.AppDatabase
import org.starfall.generative.database.repositories.RoomOAuthRecordStorage
import org.starfall.generative.integrations.security.OAuthRecordStorage
import org.starfall.generative.integrations.security.OAuthRecordStorageOwner
import org.starfall.generative.integrations.remote.RemoteMachineService
import org.starfall.generative.integrations.remote.RemoteMachineServiceOwner
import org.starfall.generative.shared.subfeatures.crashreports.logic.CrashReportStore
import org.starfall.generative.shared.subfeatures.crashreports.logic.CrashRecordingHandler
import org.starfall.generative.shared.subfeatures.auth.logic.OAuthReturnIntentProvider
import java.io.File
import org.starfall.generative.features.home.chat.ui.ChatRenderCaches
import org.starfall.generative.shared.model.ToolPayloadCache

internal enum class StartupRecovery { READY, RECOVERING, FAILED }

class GenerativeApplication : Application(), ApplicationPreferencesOwner, RemoteMachineServiceOwner, OAuthRecordStorageOwner,
    OAuthReturnIntentProvider, coil3.SingletonImageLoader.Factory {
    override val appPreferences by lazy { container.preferences.appPreferencesFlow }
    override fun stringPreferences(namespace: String): StringPreferences =
        MigratedStringPreferences.get(this, namespace)

    override fun createOAuthReturnIntent(context: android.content.Context): android.content.Intent =
        android.content.Intent(context, MainActivity::class.java)

    override val oauthRecordStorage: OAuthRecordStorage by lazy {
        RoomOAuthRecordStorage(this, AppDatabase.getInstance(this))
    }

    override fun newImageLoader(context: android.content.Context): coil3.ImageLoader =
        org.starfall.generative.shared.subfeatures.icons.logic.AppImages.createLoader(context)

    val container by lazy { AppContainer(this) }

    /** Shared with the SFTP DocumentsProvider, which Android may create before the UI. */
    override val remoteMachineService: RemoteMachineService get() = container.remoteMachineService
    internal val crashReports by lazy {
        CrashReportStore(File(filesDir, "last_crash.json"), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    }
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableStartupRecovery = MutableStateFlow(StartupRecovery.READY)
    internal val startupRecovery = mutableStartupRecovery.asStateFlow()
    private var startupJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler(
            CrashRecordingHandler(crashReports, Thread.getDefaultUncaughtExceptionHandler())
        )
        // The chat render caches are a convenience only: give the RAM back as soon as Android asks.
        registerComponentCallbacks(object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                ChatRenderCaches.onTrimMemory(level)
                if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN &&
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
                    ToolPayloadCache.clear()
                }
            }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() {
                ChatRenderCaches.clearAll()
                ToolPayloadCache.clear()
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        })
        recoverAndInitialize()
    }

    internal fun recoverAndInitialize() {
        if (startupJob?.isActive == true) return
        if (container.appDataTransfer.hasPendingRecovery) mutableStartupRecovery.value = StartupRecovery.RECOVERING
        startupJob = applicationScope.launch {
            try {
                container.appDataTransfer.recoverInterruptedRestore()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.e("AppDataRecovery", "Backup recovery failed", error)
                mutableStartupRecovery.value = StartupRecovery.FAILED
                return@launch
            }
            mutableStartupRecovery.value = StartupRecovery.READY
            container.initializeLocalData()
        }
    }
}
