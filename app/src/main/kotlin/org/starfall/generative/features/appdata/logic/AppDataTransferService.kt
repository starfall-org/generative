package org.starfall.generative.features.appdata.logic

import org.starfall.generative.database.repositories.CustomHttpToolRepository
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.starfall.generative.R
import org.starfall.generative.features.appdata.model.AppDataBackup
import org.starfall.generative.features.appdata.model.RemoteTerminalPreferencesState
import org.starfall.generative.features.appdata.model.ZipAppDataBackup
import org.starfall.generative.integrations.remote.RemoteMachineService
import org.starfall.generative.shared.subfeatures.media.logic.ToolFiles
import org.starfall.generative.integrations.files.AgentSkillsStore
import org.starfall.generative.shared.subfeatures.icons.logic.IconStore
import org.starfall.generative.database.repositories.ConversationRepository
import org.starfall.generative.database.repositories.McpRepository
import org.starfall.generative.database.repositories.ModelRepository
import org.starfall.generative.database.repositories.ProfileRepository
import org.starfall.generative.database.repositories.SpeechRepository
import org.starfall.generative.database.repositories.VoiceRepository
import org.starfall.generative.integrations.speech.supportsVoiceModel
import org.starfall.generative.shared.model.VoiceSource
import org.starfall.generative.shared.helpers.locale.AppLocale
import org.starfall.generative.database.preferences.AppPreferencesRepository
import org.starfall.generative.database.preferences.ToolSettingsStore
import org.starfall.generative.database.preferences.RemoteTerminalPreferenceStore
import org.starfall.generative.database.preferences.normalizeLegacyTerminalInput

data class AppDataImportResult(
    val itemCount: Int,
    val fullRestore: Boolean
)

/** Coordinates a complete, portable application backup rather than exporting individual tables. */
class AppDataTransferService(
    private val context: Context,
    private val modelRepository: ModelRepository,
    private val mcpRepository: McpRepository,
    private val speechRepository: SpeechRepository,
    private val profileRepository: ProfileRepository,
    private val conversationRepository: ConversationRepository,
    private val preferencesRepository: AppPreferencesRepository,
    private val toolSettingsStore: ToolSettingsStore,
    private val iconStore: IconStore,
    private val toolFiles: ToolFiles,
    private val remoteMachineService: RemoteMachineService,
    private val customHttpTools: CustomHttpToolRepository? = null,
    private val voiceRepository: VoiceRepository? = null
) {
    private val restoreMutex = Mutex()
    private val agentSkillsStore = AgentSkillsStore(context)
    private val transferScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val transferStateLock = Any()
    private var exportAwaitingPicker: File? = null
    private val activeExportWrites = mutableSetOf<String>()
    private val _preparingExport = MutableStateFlow(false)
    private val _preparedExport = MutableStateFlow<File?>(null)
    private val _importInProgress = MutableStateFlow(false)

    val preparingExport: StateFlow<Boolean> = _preparingExport.asStateFlow()
    val preparedExport: StateFlow<File?> = _preparedExport.asStateFlow()
    val importInProgress: StateFlow<Boolean> = _importInProgress.asStateFlow()

    internal val exportCacheDirectory: File get() = File(context.cacheDir, "backup-exports")
    internal val recoveryDirectory: File get() = File(context.filesDir, "backup-recovery")
    internal val pendingRecoveryArchive: File get() = File(recoveryDirectory, "restore-pending.zip")
    val hasPendingRecovery: Boolean get() = pendingRecoveryArchive.exists()
    internal enum class RestoreCheckpoint { CATALOGS_AND_HISTORY, SETTINGS_AND_CREDENTIALS, ICONS_AND_MEDIA }

    internal var afterRestoreCheckpointForTest: ((RestoreCheckpoint, isRollback: Boolean) -> Unit)? = null

    suspend fun createZipBackup(
        directory: File = exportCacheDirectory,
        prefix: String = "generative-backup-"
    ): File = withContext(Dispatchers.IO) {
        require(directory.mkdirs() || directory.isDirectory) { "Could not create backup directory." }
        // A cold RemoteMachineStore loads/decrypts asynchronously; do not export its placeholder state.
        remoteMachineService.store.awaitInitialized()
        modelRepository.awaitModelConfigurationMemoryWrites()
        val storedFiles = toolFiles.backupFiles()
        val uploadFiles = toolFiles.backupUploads()
        val backedUpFileNames = storedFiles.keys + uploadFiles.keys
        val backup = AppDataBackup(
            exportedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()),
            providers = modelRepository.loadProvidersForExport(),
            providerGroups = modelRepository.allGroups.first(),
            mcpServers = mcpRepository.loadServersForExport(),
            customHttpTools = customHttpTools?.snapshot().orEmpty(),
            speechServices = speechRepository.allServices.first(),
            voiceServices = voiceRepository?.allServices?.first(),
            conversations = conversationRepository.conversationList.first().mapNotNull { conversationRepository.loadById(it.id) },
            storedFileNames = storedFiles.keys.sorted(),
            uploadFileNames = uploadFiles.keys.sorted(),
            recursiveStorage = true,
            generatedMediaNames = toolFiles.generatedMediaNames().filter { it in backedUpFileNames }.sorted(),
            importedMediaNames = toolFiles.importedMediaNames().mapValues { (_, names) ->
                names.filter { it in backedUpFileNames }
            }.filterValues { it.isNotEmpty() },
            profiles = profileRepository.allProfiles.first(),
            appPreferences = preferencesRepository.backupSnapshot(),
            toolSettings = toolSettingsStore.snapshot(),
            remoteMachines = remoteMachineService.state.value,
            remoteTerminalPreferences = exportRemoteTerminalPreferences(),
            icons = iconStore.exportState(),
            accountCredentials = modelRepository.exportAccountCredentials(),
            mcpOAuthTokens = mcpRepository.exportOAuthTokens(),
            modelConfigurationMemory = modelRepository.exportModelConfigurationMemory()
        )
        val iconFiles = backup.icons.files.associateWith { name ->
            iconStore.exportFile(name) ?: error("The icon file $name is missing.")
        }
        val identityFiles = remoteMachineService.exportIdentityFiles()
        val skillFiles = agentSkillsStore.exportFiles()
        val destination = File.createTempFile(prefix, ".zip", directory)
        try {
            destination.outputStream().use { output ->
                writeZipBackup(output, backup, iconFiles, storedFiles, identityFiles, skillFiles, uploadFiles)
            }
            destination
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    /** Prepares an export archive in the background so Activity recreation does not cancel it. */
    fun prepareExport() {
        val started = synchronized(transferStateLock) {
            if (_preparingExport.value || _preparedExport.value != null || _importInProgress.value) {
                false
            } else {
                // The document flow only requests a new export with no pending picker.
                // Release an old claim if the previous Activity was discarded without a result.
                exportAwaitingPicker = null
                _preparingExport.value = true
                true
            }
        }
        if (!started) return

        transferScope.launch {
            var created: File? = null
            try {
                cleanupAbandonedExportsInternal(retainedPath = null, ignorePreparingFlag = true)
                created = createZipBackup()
                synchronized(transferStateLock) {
                    _preparedExport.value = created
                }
            } catch (cancelled: CancellationException) {
                created?.delete()
                throw cancelled
            } catch (_: Exception) {
                created?.delete()
                showToast(R.string.export_prepare_failed, Toast.LENGTH_LONG)
            } finally {
                synchronized(transferStateLock) {
                    _preparingExport.value = false
                }
            }
        }
    }

    /** Claims the prepared export archive immediately before launching the system document picker. */
    fun consumePreparedExport(): File? = synchronized(transferStateLock) {
        val archive = _preparedExport.value ?: return@synchronized null
        exportAwaitingPicker = archive
        _preparedExport.value = null
        archive
    }

    fun discardExport(archive: File?) {
        if (archive == null) return
        synchronized(transferStateLock) {
            if (exportAwaitingPicker == archive) exportAwaitingPicker = null
            if (archive.absolutePath !in activeExportWrites) archive.delete()
        }
    }

    /** Copies [archive] to the user-selected [uri] and always deletes the cached archive afterwards. */
    fun writeExportToUri(uri: Uri, archive: File) {
        val path = archive.absolutePath
        synchronized(transferStateLock) {
            if (!activeExportWrites.add(path)) return
            if (exportAwaitingPicker == archive) exportAwaitingPicker = null
        }
        transferScope.launch {
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    FileInputStream(archive).use { it.copyTo(output) }
                } ?: error(localizedContext().getString(R.string.export_open_file_failed))
                showToast(R.string.export_zip_success, Toast.LENGTH_SHORT)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showToast(R.string.export_write_failed, Toast.LENGTH_LONG)
            } finally {
                synchronized(transferStateLock) {
                    archive.delete()
                    activeExportWrites -= path
                    if (!_preparingExport.value) deleteDirectoryIfEmpty(exportCacheDirectory)
                }
            }
        }
    }

    /** Deletes cached export archives whose picker handoff was abandoned across process death. */
    fun cleanupAbandonedExports(retainedPath: String? = null) {
        cleanupAbandonedExportsInternal(retainedPath = retainedPath, ignorePreparingFlag = false)
    }

    private fun cleanupAbandonedExportsInternal(retainedPath: String?, ignorePreparingFlag: Boolean) {
        synchronized(transferStateLock) {
            if (!ignorePreparingFlag && _preparingExport.value) return
            val protectedPaths = buildSet {
                addAll(activeExportWrites)
                _preparedExport.value?.absolutePath?.let(::add)
                exportAwaitingPicker?.absolutePath?.let(::add)
                retainedPath?.takeIf { it.isNotBlank() }?.let(::add)
            }
            val directory = exportCacheDirectory
            directory.listFiles()?.forEach { candidate ->
                if (candidate.absolutePath !in protectedPaths) candidate.deleteRecursively()
            }
            deleteDirectoryIfEmpty(directory)
        }
    }

    /** Runs a picker-selected import on the application transfer scope so recreation cannot abort it. */
    fun importFromUri(
        uri: Uri,
        beforeFullRestore: suspend () -> Unit,
        afterFullRestore: suspend (Boolean) -> Unit
    ) {
        val started = synchronized(transferStateLock) {
            if (_importInProgress.value || _preparingExport.value) {
                false
            } else {
                _importInProgress.value = true
                true
            }
        }
        if (!started) return

        transferScope.launch {
            var chatPreparedForRestore = false
            var restoreSucceeded = false
            try {
                val fileName = context.contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                val result = context.contentResolver.openInputStream(uri)?.use { input ->
                    import(input, fileName) {
                        // Invoked only after the ZIP manifest, entries and file sets validate.
                        beforeFullRestore()
                        chatPreparedForRestore = true
                    }
                } ?: error(localizedContext().getString(R.string.export_open_file_failed))
                restoreSucceeded = result.fullRestore
                showToastText(
                    localizedContext().getString(R.string.import_success, result.itemCount),
                    Toast.LENGTH_SHORT
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showToastText(
                    localizedContext().getString(R.string.import_failed, error.message.orEmpty()),
                    Toast.LENGTH_LONG
                )
            } finally {
                try {
                    if (chatPreparedForRestore) {
                        withContext(NonCancellable) { afterFullRestore(restoreSucceeded) }
                    }
                } finally {
                    synchronized(transferStateLock) {
                        _importInProgress.value = false
                    }
                }
            }
        }
    }

    suspend fun import(
        input: InputStream,
        fileNameHint: String? = null,
        beforeFullRestore: suspend () -> Unit
    ): AppDataImportResult = withContext(Dispatchers.IO) {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input)
        buffered.mark(2)
        val firstByte = buffered.read()
        val secondByte = buffered.read()
        buffered.reset()
        val isZip = firstByte == 'P'.code && secondByte == 'K'.code
        if (isZip || fileNameHint.orEmpty().lowercase(Locale.ROOT).endsWith(".zip")) {
            val staging = createStagingDirectory("generative-import-")
            try {
                val backup = readZipBackup(buffered, staging)
                restoreFullBackup(backup, beforeFullRestore)
                AppDataImportResult(itemCount = backup.data.providers.size + backup.data.providerGroups.size +
                    backup.data.mcpServers.size + backup.data.customHttpTools.size + backup.data.speechServices.size + backup.data.conversations.size +
                    backup.data.profiles.size + backup.data.voiceServices.orEmpty().size, fullRestore = true)
            } finally {
                staging.deleteRecursively()
            }
        } else {
            val raw = buffered.reader(Charsets.UTF_8).use { it.readText() }
            val backup = parseFullAppDataExport(raw, fileNameHint)
            if (backup.providers != null || backup.providerGroups != null) {
                modelRepository.importProviders(backup.providers.orEmpty(), backup.providerGroups)
            }
            backup.mcpServers?.let { it.forEach { server -> mcpRepository.saveServer(server) } }
            backup.speechServices?.let { it.forEach { service -> speechRepository.saveService(service) } }
            backup.voiceServices?.forEach { voiceRepository?.save(it) }
            backup.conversations?.let { it.forEach { conversation -> conversationRepository.saveConversation(conversation) } }
            AppDataImportResult(
                itemCount = backup.providers.orEmpty().size + backup.providerGroups.orEmpty().size +
                    backup.mcpServers.orEmpty().size + backup.speechServices.orEmpty().size +
                    backup.conversations.orEmpty().size + backup.voiceServices.orEmpty().size,
                fullRestore = false
            )
        }
    }

    private suspend fun restoreFullBackup(
        imported: ZipAppDataBackup,
        beforeFullRestore: suspend () -> Unit
    ) = restoreMutex.withLock {
        // Reject malformed archives before asking the chat UI to discard transient state.
        validateBackupFiles(imported)
        beforeFullRestore()

        withContext(NonCancellable) {
            // Recover an earlier incomplete transaction before replacing its only safety snapshot.
            if (hasPendingRecovery) rollbackPendingRestore()
            val prepared = createZipBackup(directory = recoveryDirectory, prefix = "restore-preparing-")
            val safetySnapshot = pendingRecoveryArchive
            try {
                java.io.RandomAccessFile(prepared, "rw").use { it.fd.sync() }
                check(prepared.renameTo(safetySnapshot)) { "Could not commit the restore recovery archive." }
                try {
                    applyFullBackup(imported, isRollback = false)
                } catch (restoreError: Throwable) {
                    try {
                        rollbackPendingRestore()
                    } catch (rollbackError: Throwable) {
                        val reason = restoreError.message?.takeIf { it.isNotBlank() }
                            ?: restoreError::class.simpleName ?: "unknown error"
                        throw IllegalStateException(
                            "Restore failed ($reason) and automatic rollback also failed; " +
                                "app data may be inconsistent. A recovery archive was kept at ${safetySnapshot.absolutePath}.",
                            restoreError
                        ).also { it.addSuppressed(rollbackError) }
                    }
                    throw restoreError
                }
                finishPendingRestore()
            } finally {
                prepared.delete()
                deleteDirectoryIfEmpty(recoveryDirectory)
            }
        }
    }

    /** A committed safety archive survives process death until restore or rollback finishes. */
    suspend fun recoverInterruptedRestore() = withContext(Dispatchers.IO) {
        restoreMutex.withLock {
            recoveryDirectory.listFiles().orEmpty().filter { it.name.startsWith("restore-preparing-") }
                .forEach { it.delete() }
            if (hasPendingRecovery) withContext(NonCancellable) { rollbackPendingRestore() }
            deleteDirectoryIfEmpty(recoveryDirectory)
        }
    }

    private suspend fun rollbackPendingRestore() {
        val staging = createStagingDirectory("generative-rollback-")
        try {
            val previous = FileInputStream(pendingRecoveryArchive).use { readZipBackup(it, staging) }
            validateBackupFiles(previous)
            applyFullBackup(previous, isRollback = true)
            finishPendingRestore()
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun finishPendingRestore() {
        check(pendingRecoveryArchive.delete()) { "Could not finish the restore recovery transaction." }
    }

    private fun validateBackupFiles(imported: ZipAppDataBackup) {
        val data = imported.data
        val voiceIds = data.voiceServices.orEmpty().map { it.id }
        require(voiceIds.distinct().size == voiceIds.size) { "The backup contains duplicate voice service IDs." }
        data.customHttpTools.forEach { it.validate() }
        require(data.customHttpTools.map { it.id }.distinct().size == data.customHttpTools.size) {
            "The backup contains duplicate Custom HTTP Tool IDs."
        }
        require(data.icons.files.toSet() == imported.iconFiles.keys) {
            "The icon files in the backup do not match its manifest."
        }
        require(data.remoteMachines.identities.map { it.id }.toSet() == imported.remoteIdentityFiles.keys) {
            "The SSH identity files in the backup do not match its manifest."
        }
        require(data.storedFileNames.toSet() == imported.toolFiles.keys &&
            data.uploadFileNames.toSet() == imported.uploadFiles.keys) {
            "The stored files in the backup do not match its manifest."
        }
        listOf(imported.toolFiles.keys, imported.uploadFiles.keys, imported.skillFiles.keys).forEach { paths ->
            require(paths.none { path ->
                path.indices.any { index -> path[index] == '/' && path.substring(0, index) in paths }
            }) { "The backup uses the same path as a file and a directory." }
        }
        val allBackedUpFiles = imported.toolFiles.keys + imported.uploadFiles.keys
        require(data.recursiveStorage || allBackedUpFiles.none { '/' in it }) {
            "The backup lists nested files without recursive storage metadata."
        }
        require(data.generatedMediaNames.all { it in allBackedUpFiles } &&
            data.importedMediaNames.values.flatten().all { it in allBackedUpFiles }) {
            "Media ownership references files missing from the backup."
        }
        val backedUpSkills = data.appPreferences.agentSkills.skills.map { it.name }.toSet()
        require(imported.skillFiles.keys.all { path ->
            path.substringBefore('/') in backedUpSkills
        }) { "The backup contains files for unknown skills." }
        require(data.remoteMachines.identities.map { it.id }.distinct().size == data.remoteMachines.identities.size) {
            "The backup contains duplicate SSH identity IDs."
        }
    }

    private suspend fun applyFullBackup(imported: ZipAppDataBackup, isRollback: Boolean) {
        // Restore and rollback use the same order. The catalog must exist before resolving
        // settings and credentials, and history is needed to rebuild media ownership.
        restoreCatalogsAndHistory(imported.data)
        afterRestoreCheckpointForTest?.invoke(RestoreCheckpoint.CATALOGS_AND_HISTORY, isRollback)
        restoreSettingsAndCredentials(imported)
        afterRestoreCheckpointForTest?.invoke(RestoreCheckpoint.SETTINGS_AND_CREDENTIALS, isRollback)
        restoreIconsAndMedia(imported)
        afterRestoreCheckpointForTest?.invoke(RestoreCheckpoint.ICONS_AND_MEDIA, isRollback)
        remoteMachineService.replaceState(imported.data.remoteMachines, imported.remoteIdentityFiles)
    }

    private suspend fun restoreCatalogsAndHistory(data: AppDataBackup) {
        modelRepository.replaceAll(data.providers, data.providerGroups)
        mcpRepository.replaceAll(data.mcpServers)
        customHttpTools?.replaceAll(data.customHttpTools)
        speechRepository.replaceAll(data.speechServices)
        data.voiceServices?.let { voiceRepository?.replaceAll(it) }
        profileRepository.replaceAll(data.profiles)
        conversationRepository.replaceAll(data.conversations)
    }

    private suspend fun restoreSettingsAndCredentials(imported: ZipAppDataBackup) {
        val data = imported.data
        // Legacy archives have no voice catalog. Keep local services and settings in that case.
        val voicePrefs = if (data.voiceServices == null) preferencesRepository.appPreferencesFlow.first()
            else data.appPreferences
        val restoredVoice = voiceRepository?.allServices?.first()
            ?.firstOrNull { it.id == voicePrefs.selectedVoiceServiceId }
        val provider = data.providers.firstOrNull { it.id == restoredVoice?.providerId }
        val selectedVoice = restoredVoice?.takeIf {
            it.source == VoiceSource.SYSTEM || provider?.let { p ->
                supportsVoiceModel(p, it.modelId.orEmpty())
            } == true
        }?.id
        preferencesRepository.replace(data.appPreferences.copy(
            selectedVoiceServiceId = selectedVoice,
            showVoiceAsGrid = voicePrefs.showVoiceAsGrid,
            voiceModeEnabled = voicePrefs.voiceModeEnabled,
            voiceAutoSendDelaySeconds = voicePrefs.voiceAutoSendDelaySeconds
        ), skillFiles = imported.skillFiles)
        toolSettingsStore.replace(data.toolSettings)
        modelRepository.importAccountCredentials(data.accountCredentials)
        mcpRepository.importOAuthTokens(data.mcpOAuthTokens)
        modelRepository.awaitModelConfigurationMemoryWrites()
        modelRepository.importModelConfigurationMemory(data.modelConfigurationMemory)
        restoreRemoteTerminalPreferences(data.remoteTerminalPreferences)
    }

    private suspend fun restoreIconsAndMedia(imported: ZipAppDataBackup) {
        val data = imported.data
        iconStore.restore(data.icons, imported.iconFiles)
        toolFiles.clearForRestore(recursive = data.recursiveStorage)
        imported.toolFiles.forEach { (name, file) ->
            FileInputStream(file).use { toolFiles.restore(name, it) }
        }
        imported.uploadFiles.forEach { (name, file) ->
            FileInputStream(file).use { toolFiles.restoreUpload(name, it) }
        }
        // Older backups lack provenance; rebuild generated ownership from conversation history.
        toolFiles.replaceMediaProvenance(data.generatedMediaNames, data.importedMediaNames)
        toolFiles.markGeneratedMedia(conversationRepository.generatedFileReferences())
    }

    private suspend fun localizedContext(): Context {
        val settings = preferencesRepository.appPreferencesFlow.first()
        return AppLocale.wrap(context, settings.useSystemLanguage, settings.selectedLanguage)
    }

    private suspend fun showToast(resId: Int, duration: Int) {
        withContext(Dispatchers.Main) {
            Toast.makeText(localizedContext(), resId, duration).show()
        }
    }

    private suspend fun showToastText(message: String, duration: Int) {
        withContext(Dispatchers.Main) {
            Toast.makeText(localizedContext(), message, duration).show()
        }
    }

    private fun deleteDirectoryIfEmpty(directory: File) {
        if (directory.isDirectory && directory.list()?.isEmpty() == true) {
            directory.delete()
        }
    }

    private fun createStagingDirectory(prefix: String): File =
        File.createTempFile(prefix, "", context.cacheDir).apply {
            check(delete() && mkdirs()) { "Could not create temporary restore directory." }
        }

    private suspend fun exportRemoteTerminalPreferences(): RemoteTerminalPreferencesState {
        val values = RemoteTerminalPreferenceStore.getInstance(context).snapshot().asMap()
        return RemoteTerminalPreferencesState(
            ints = values.mapNotNull { (key, value) -> (value as? Int)?.let { key.name to it } }.toMap(),
            booleans = values.mapNotNull { (key, value) -> (value as? Boolean)?.let { key.name to it } }.toMap(),
            strings = values.mapNotNull { (key, value) -> (value as? String)?.let { key.name to it } }.toMap()
        )
    }

    private suspend fun restoreRemoteTerminalPreferences(state: RemoteTerminalPreferencesState) {
        RemoteTerminalPreferenceStore.getInstance(context).updateAndWait { preferences ->
            preferences.clear()
            state.ints.forEach { (key, value) -> preferences[intPreferencesKey(key)] = value }
            state.booleans.forEach { (key, value) -> preferences[booleanPreferencesKey(key)] = value }
            state.strings.forEach { (key, value) -> preferences[stringPreferencesKey(key)] = value }
            preferences.normalizeLegacyTerminalInput()
        }
    }
}
