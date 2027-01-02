package com.nuvio.tv.updater

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "UpdateInstall"
private const val READ_MS = 4_000L
private const val CHECK_EVERY_MS = 15 * 60_000L
/** Coming back to the app looks again when the last look is this old. */
private const val OPENED_GAP_MS = 3 * 60_000L
/** How long a closed bubble stays away while the app goes on being used. */
private const val LATER_MS = 2 * 60 * 60_000L

data class UpdateUiState(
    val isChecking: Boolean = false,
    val update: AppUpdate? = null,
    val isUpdateAvailable: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val downloadedApkPath: String? = null,
    /** The update is being handed to Android, which then closes the app. */
    val isInstalling: Boolean = false,
    val showBanner: Boolean = false,
    val showUnknownSourcesDialog: Boolean = false,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val updateBannerEnabled: Boolean = true,
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
    val autoInstallEnabled: Boolean = false,
    val autoInstallSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    val autoInstallNoticeEnabled: Boolean = true,
    /** Updates the user installs carry dex metadata; off sends them through the system installer screen. */
    val optimizeDuringInstall: Boolean = false,
    val optimizeDuringInstallSupported: Boolean = ApkInstaller.supportsDexMetadata,
    /** Asks before the first optimized install since the setting was turned on, as the app closes with nothing on screen. */
    val showOptimizedInstallNotice: Boolean = false,
    /** Release installed automatically since the last launch, shown in the banner until dismissed. */
    val installedUpdate: AppUpdate? = null
)

@HiltViewModel
class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updateRepository: UpdateRepository,
    private val updatePreferences: UpdatePreferences,
    private val downloadStore: UpdateDownloadStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(UpdateUiState())
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()
    private var updateCheckJob: Job? = null
    private var downloadJob: Job? = null
    /** Closed without updating, and when: it comes back once the app is opened again after a while, not for good. */
    private var laterTag: String? = null
    private var laterAt = 0L
    private var checkedAt = 0L

    init {
        viewModelScope.launch {
            val enabled = updatePreferences.updateBannerEnabled.first()
            val channel = updatePreferences.getOrInitializeUpdateChannel()
            val autoInstallEnabled = updatePreferences.autoInstallEnabled.first()
            val autoInstallNoticeEnabled = updatePreferences.autoInstallNoticeEnabled.first()
            val optimizeDuringInstall = updatePreferences.optimizeDuringInstall.first()
            _uiState.update {
                it.copy(
                    updateBannerEnabled = enabled,
                    updateChannel = channel,
                    autoInstallEnabled = autoInstallEnabled,
                    autoInstallNoticeEnabled = autoInstallNoticeEnabled,
                    optimizeDuringInstall = optimizeDuringInstall
                )
            }
            downloadStore.clearIfInstalled()
            consumeAutoInstalledUpdate()
            syncBackgroundJobs()
            if (enabled && AppFeaturePolicy.inAppUpdatesEnabled) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
        viewModelScope.launch { UpdateFinish.askIfDue(context, updatePreferences) }
        viewModelScope.launch {
            UpdateInstallEnded.ends.collect { end ->
                _uiState.update { it.copy(isInstalling = false, showBanner = it.update != null, errorMessage = end.problem) }
            }
        }
        // Fork: again on waking from standby, and an install at standby (UpdateOnWake).
        viewModelScope.launch { UpdateOnWake.watch(context, updatePreferences, downloadStore) { laterTag = null; checkForUpdates(force = false, showNoUpdateFeedback = false) } }
        // Fork: and while it is in use, so a new version shows up in the middle of whatever is on.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(CHECK_EVERY_MS)
                lookQuietly()
            }
        }
    }

    /** Not under a bubble that is up already, nor in the middle of an update. */
    private fun lookQuietly() {
        val state = _uiState.value
        if (!AppFeaturePolicy.inAppUpdatesEnabled || state.showBanner || state.isChecking || state.isDownloading || state.isInstalling) return
        if (!com.nuvio.tv.core.launcher.StartPageReturn.screenOn.value) return
        checkForUpdates(force = false, showNoUpdateFeedback = false)
    }

    /** The app is in front again, from another app or the screensaver. */
    fun onAppOpened() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - laterAt > LATER_MS) laterTag = null
        if (checkedAt != 0L && now - checkedAt > OPENED_GAP_MS) lookQuietly()
    }

    fun checkForUpdates(force: Boolean, showNoUpdateFeedback: Boolean) {
        if (!force && !_uiState.value.updateBannerEnabled) return
        checkedAt = android.os.SystemClock.elapsedRealtime()

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            val channel = _uiState.value.updateChannel
            _uiState.update {
                it.copy(
                    isChecking = true,
                    showBanner = false,
                    showUnknownSourcesDialog = false,
                    errorMessage = null,
                    feedbackMessage = null
                )
            }

            val dismissedTag = laterTag
            val result = updateRepository.getLatestUpdate(channel, manual = force)
            currentCoroutineContext().ensureActive()
            updatePreferences.setLastCheckAtMs(System.currentTimeMillis())

            result
                .onSuccess { update ->
                    val remoteNewer = downloadStore.isNewer(update.tag) ||
                        (force && channel == UpdateChannel.STABLE && update.returnsToStable)
                    val downloadedFile = if (remoteNewer) downloadStore.downloadedFileFor(update) else null
                    // The release just installed carries the notes the "updated" banner can show.
                    val installedUpdate = _uiState.value.installedUpdate?.let { installed ->
                        if (installed.tag == update.tag) update else installed
                    }
                    if (remoteNewer && !update.returnsToStable && downloadedFile == null && update.tag != dismissedTag && AppFeaturePolicy.inAppUpdatesEnabled) {
                        UpdateJobService.scheduleCheckNow(context, manual = force)
                    }
                    val shouldShow = UpdateBannerPolicy.shouldShow(
                        isRemoteNewer = remoteNewer,
                        force = force,
                        bannerEnabled = _uiState.value.updateBannerEnabled,
                        dismissedTag = dismissedTag,
                        updateTag = update.tag
                    )

                    _uiState.update { state ->
                        state.copy(
                            isChecking = false,
                            update = update.takeIf { remoteNewer },
                            isUpdateAvailable = remoteNewer,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = downloadedFile?.absolutePath
                                ?: state.downloadedApkPath.takeIf { remoteNewer && state.update?.tag == update.tag },
                            showBanner = shouldShow || installedUpdate != null,
                            installedUpdate = installedUpdate,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback && !remoteNewer) {
                                noUpdateFeedback(channel)
                            } else {
                                null
                            }
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isChecking = false,
                            update = null,
                            isUpdateAvailable = false,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            showBanner = it.installedUpdate != null,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback) {
                                if (error is NoEligibleUpdateException) {
                                    noUpdateFeedback(channel)
                                } else {
                                    UpdateNetwork.words(context, error.message ?: context.getString(R.string.update_error_check_failed))
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
        }
    }

    private fun noUpdateFeedback(channel: UpdateChannel): String =
        if (channel == UpdateChannel.STABLE && VersionUtils.isPrerelease(BuildConfig.VERSION_NAME)) {
            context.getString(R.string.update_waiting_for_stable)
        } else {
            context.getString(R.string.update_latest_version)
        }

    /** Stops the download the user is watching. The update stays on offer. */
    private fun cancelDownload() {
        downloadJob?.cancel()
        _uiState.update { it.copy(isDownloading = false, downloadProgress = null, showBanner = false) }
    }

    fun dismissBanner() {
        val state = _uiState.value
        if (state.isInstalling) return
        if (state.isDownloading) return cancelDownload()
        _uiState.update {
            it.copy(
                showBanner = false,
                showUnknownSourcesDialog = false,
                errorMessage = null,
                installedUpdate = null
            )
        }
        val tag = state.update?.tag
        if (tag != null) {
            laterTag = tag
            laterAt = android.os.SystemClock.elapsedRealtime()
        }
    }

    fun dismissUnknownSourcesDialog() {
        _uiState.update { it.copy(showUnknownSourcesDialog = false) }
    }

    fun consumeFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun setUpdateBannerEnabled(enabled: Boolean) {
        val changed = _uiState.value.updateBannerEnabled != enabled
        _uiState.update {
            it.copy(
                updateBannerEnabled = enabled,
                showBanner = if (enabled) it.showBanner else false,
                showUnknownSourcesDialog = if (enabled) it.showUnknownSourcesDialog else false
            )
        }
        viewModelScope.launch {
            updatePreferences.setUpdateBannerEnabled(enabled)
            syncBackgroundJobs()
            if (enabled && changed && AppFeaturePolicy.inAppUpdatesEnabled) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
    }

    fun setUpdateChannel(channel: UpdateChannel) {
        val state = _uiState.value
        if (state.updateChannel == channel) return

        updateCheckJob?.cancel()
        downloadJob?.cancel()
        UpdateJobService.cancelIdleInstall(context)
        _uiState.update {
            it.copy(
                updateChannel = channel,
                showOptimizedInstallNotice = false,
                isChecking = false,
                update = null,
                isUpdateAvailable = false,
                isDownloading = false,
                downloadProgress = null,
                downloadedApkPath = null,
                showBanner = false,
                showUnknownSourcesDialog = false,
                errorMessage = null,
                feedbackMessage = null
            )
        }
        viewModelScope.launch {
            updatePreferences.setUpdateChannel(channel)
            downloadStore.clear()
            if (_uiState.value.updateChannel != channel) return@launch
            if (AppFeaturePolicy.inAppUpdatesEnabled) {
                checkForUpdates(force = true, showNoUpdateFeedback = false)
            }
        }
    }

    fun downloadUpdate() {
        val update = _uiState.value.update ?: return

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    errorMessage = null
                )
            }

            val job = currentCoroutineContext()[Job]
            // The background may already be downloading this release: its progress is shown then.
            val watching = launch {
                downloadStore.progress.collect { progress -> if (progress != null) _uiState.update { it.copy(downloadProgress = progress) } }
            }
            val result = withContext(Dispatchers.IO) {
                downloadStore.download(update) { _, _ -> job?.ensureActive() }
            }
            watching.cancel()

            currentCoroutineContext().ensureActive()
            if (_uiState.value.update != update) return@launch
            result
                .onSuccess { file ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = file.absolutePath,
                            errorMessage = null
                        )
                    }
                    installUpdateOrRequestPermission()
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            errorMessage = UpdateNetwork.words(context, error.message ?: context.getString(R.string.update_error_download_failed)),
                            showBanner = true
                        )
                    }
                }
        }
    }

    fun installUpdateOrRequestPermission() {
        val apkPath = _uiState.value.downloadedApkPath ?: return
        val apkFile = File(apkPath)
        if (!apkFile.exists()) {
            _uiState.update {
                it.copy(
                    errorMessage = context.getString(R.string.update_error_apk_missing),
                    showBanner = true
                )
            }
            return
        }

        if (!ApkInstaller.canRequestPackageInstalls(context)) {
            _uiState.update { it.copy(showUnknownSourcesDialog = true, showBanner = true) }
            return
        }

        _uiState.update { it.copy(showUnknownSourcesDialog = false, errorMessage = null) }
        // Fork: see updateInstallRoute. Before Android 13, without dex metadata a session install gains nothing over
        // the system installer, whose screen stays up while the app is closed and offers to open it again.
        val route = updateInstallRoute(Build.VERSION.SDK_INT, _uiState.value.optimizeDuringInstall)
        viewModelScope.launch(Dispatchers.IO) {
            if (route == UpdateInstallRoute.SYSTEM_INSTALLER) {
                launchSystemInstaller(apkFile)
                return@launch
            }
            if (route == UpdateInstallRoute.SESSION) {
                _uiState.update { it.copy(isInstalling = true, showBanner = true) }
                val shownAt = android.os.SystemClock.elapsedRealtime()
                updatePreferences.setOptimizeLaterTag(null) // Compiled in this one go
                val whole = _uiState.value.optimizeDuringInstall
                // Long enough to read that the app is about to close.
                kotlinx.coroutines.delay((READ_MS - (android.os.SystemClock.elapsedRealtime() - shownAt)).coerceAtLeast(0))
                installSession(apkFile, whole)
                return@launch
            }
            if (!updatePreferences.optimizedInstallNoticeShown.first()) {
                _uiState.update { it.copy(showOptimizedInstallNotice = true) }
                return@launch
            }
            runCatching { ApkInstaller.install(context, apkFile, background = false) }
                .onFailure {
                    Log.w(TAG, "Session install failed, falling back to the system installer", it)
                    launchSystemInstaller(apkFile)
                }
        }
    }

    fun confirmOptimizedInstall() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
        viewModelScope.launch {
            updatePreferences.setOptimizedInstallNoticeShown()
            installUpdateOrRequestPermission()
        }
    }

    // Leaves the setting on, so the notice comes back with the next update.
    fun installWithSystemInstaller() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
        val apkFile = _uiState.value.downloadedApkPath?.let(::File) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            // Fork: from Android 13 the system installer would switch the Home button override off (updateInstallRoute).
            if (updateInstallRoute(Build.VERSION.SDK_INT, optimize = false) == UpdateInstallRoute.SESSION) installSession(apkFile, compiled = false)
            else launchSystemInstaller(apkFile)
        }
    }

    /** [compiled]: Android prepares the new version in the same go. Should that fail, it goes in without (UpdateInstallResultReceiver). */
    private fun installSession(apkFile: File, compiled: Boolean) {
        runCatching { ApkInstaller.install(context, apkFile, background = false, withDexMetadata = compiled) }
            .onFailure {
                Log.w(TAG, "Session install failed, falling back to the system installer", it)
                launchSystemInstaller(apkFile)
            }
    }

    fun dismissOptimizedInstallNotice() {
        _uiState.update { it.copy(showOptimizedInstallNotice = false) }
    }

    private fun launchSystemInstaller(apkFile: File) {
        runCatching { ApkInstaller.launchSystemInstaller(context, apkFile) }
            .onFailure { error -> Log.w(TAG, "System installer failed", error) }
        _uiState.update { it.copy(isInstalling = false) }
    }

    // Shows the "updated" banner once after the idle job installed a release, then forgets it.
    private suspend fun consumeAutoInstalledUpdate() {
        val tag = updatePreferences.autoInstalledTag.first() ?: return
        // Still older than the installed version means the install has not happened yet.
        if (VersionUtils.isRemoteNewer(tag, BuildConfig.VERSION_NAME)) return
        updatePreferences.setAutoInstalledTag(null)
        if (VersionUtils.isRemoteNewer(BuildConfig.VERSION_NAME, tag)) return
        if (!_uiState.value.autoInstallNoticeEnabled) return
        val installed = AppUpdate(
            tag = tag,
            title = tag,
            notes = "",
            releaseUrl = null,
            assetName = "",
            assetUrl = "",
            assetSizeBytes = null
        )
        _uiState.update { it.copy(installedUpdate = installed, showBanner = true) }
    }

    fun setAutoInstallNoticeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallNoticeEnabled = enabled) }
        viewModelScope.launch { updatePreferences.setAutoInstallNoticeEnabled(enabled) }
    }

    fun setOptimizeDuringInstall(enabled: Boolean) {
        _uiState.update { it.copy(optimizeDuringInstall = enabled) }
        viewModelScope.launch { updatePreferences.setOptimizeDuringInstall(enabled) }
    }

    fun setAutoInstallEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallEnabled = enabled) }
        viewModelScope.launch {
            updatePreferences.setAutoInstallEnabled(enabled)
            syncBackgroundJobs()
            if (enabled && downloadStore.pendingInstall() != null) {
                UpdateJobService.scheduleIdleInstall(context)
            }
        }
    }

    // Background checks run while the banner or automatic installs are on; the idle install job only with the latter.
    private fun syncBackgroundJobs() {
        if (!AppFeaturePolicy.inAppUpdatesEnabled) return
        val state = _uiState.value
        if (state.updateBannerEnabled || state.autoInstallEnabled) {
            UpdateJobService.schedulePeriodicCheck(context)
        } else {
            UpdateJobService.cancelPeriodicCheck(context)
        }
        if (!state.autoInstallEnabled) UpdateJobService.cancelIdleInstall(context)
    }

    fun openUnknownSourcesSettings() {
        listOfNotNull(
            ApkInstaller.buildUnknownSourcesSettingsIntent(context),
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ).any { runCatching { context.startActivity(it) }.isSuccess }
    }
}
