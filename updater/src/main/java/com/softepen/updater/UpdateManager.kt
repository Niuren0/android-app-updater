package com.softepen.updater

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Checks for a newer release, downloads its APK, verifies the SHA-256 and starts the installer.
 * Hold one instance per screen/ViewModel and pass in a scope that lives as long as the UI.
 */
class UpdateManager(
    context: Context,
    private val config: UpdateConfig,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val downloadManager =
        appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var pollingJob: Job? = null

    fun checkForUpdate() {
        scope.launch {
            _state.update { it.copy(isChecking = true, errorKind = null) }
            val result = withContext(Dispatchers.IO) { runCatching { fetchManifest(config.manifestUrl) } }
            result.fold(
                onSuccess = { manifest ->
                    val available = manifest.versionCode > config.currentVersionCode
                    _state.update {
                        it.copy(
                            isChecking = false,
                            manifest = manifest,
                            updateAvailable = available,
                            checkRound = it.checkRound + 1,
                            lastCheck = if (available) CheckOutcome.UPDATE_AVAILABLE else CheckOutcome.UP_TO_DATE
                        )
                    }
                },
                onFailure = {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            manifest = null,
                            updateAvailable = false,
                            errorKind = ErrorKind.CHECK_FAILED,
                            checkRound = it.checkRound + 1,
                            lastCheck = CheckOutcome.FAILED
                        )
                    }
                }
            )
        }
    }

    fun startDownload() {
        val manifest = _state.value.manifest ?: return
        val file = apkFile(manifest.version)
        if (file.exists()) file.delete()

        val request = DownloadManager.Request(Uri.parse(manifest.apkUrl))
            .setTitle(appContext.packageManager.getApplicationLabel(appContext.applicationInfo))
            .setDescription(appContext.getString(R.string.updater_download_description))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(file))
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)

        val downloadId = downloadManager.enqueue(request)
        _state.update {
            it.copy(downloadStatus = DownloadStatus.DOWNLOADING, downloadProgress = 0f, errorKind = null)
        }
        poll(downloadId, file, manifest.sha256)
    }

    /** Opens the system installer. If the app may not install packages yet, opens that settings page instead. */
    fun install() {
        val file = _state.value.downloadedFile ?: return
        if (!file.exists()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appContext.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(settings)
            return
        }

        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.updater.fileprovider", file)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(installIntent)
    }

    fun dismiss() {
        val status = _state.value.downloadStatus
        if (status == DownloadStatus.IDLE || status == DownloadStatus.FAILED) {
            _state.update { it.copy(updateAvailable = false, downloadStatus = DownloadStatus.IDLE, errorKind = null) }
        }
    }

    fun close() {
        pollingJob?.cancel()
    }

    private fun poll(downloadId: Long, file: File, expectedSha256: String?) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                val info = queryDownload(downloadId)
                when (info.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        _state.update { it.copy(downloadStatus = DownloadStatus.VERIFYING, downloadProgress = 1f) }
                        val valid = withContext(Dispatchers.IO) { verifySha256(file, expectedSha256) }
                        if (valid) {
                            _state.update { it.copy(downloadStatus = DownloadStatus.VERIFIED, downloadedFile = file) }
                        } else {
                            file.delete()
                            _state.update {
                                it.copy(downloadStatus = DownloadStatus.FAILED, errorKind = ErrorKind.HASH_MISMATCH)
                            }
                        }
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        _state.update {
                            it.copy(downloadStatus = DownloadStatus.FAILED, errorKind = ErrorKind.DOWNLOAD_FAILED)
                        }
                        return@launch
                    }
                    else -> _state.update { it.copy(downloadProgress = info.progress) }
                }
                delay(400)
            }
        }
    }

    private data class DownloadInfo(val status: Int, val progress: Float)

    private fun queryDownload(downloadId: Long): DownloadInfo {
        val cursor = downloadManager.query(DownloadManager.Query().setFilterById(downloadId))
            ?: return DownloadInfo(DownloadManager.STATUS_FAILED, 0f)
        cursor.use { c ->
            if (!c.moveToFirst()) return DownloadInfo(DownloadManager.STATUS_FAILED, 0f)
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            val progress = if (total > 0) done.toFloat() / total else 0f
            return DownloadInfo(status, progress)
        }
    }

    private fun apkFile(version: String): File {
        val safeVersion = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
        return File(dir, "update-$safeVersion.apk")
    }

    /** A missing hash is treated as failure: the manifest must publish sha256 for updates to install. */
    private fun verifySha256(file: File, expected: String?): Boolean {
        if (expected.isNullOrBlank() || !file.exists()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expected.trim(), ignoreCase = true)
    }
}
