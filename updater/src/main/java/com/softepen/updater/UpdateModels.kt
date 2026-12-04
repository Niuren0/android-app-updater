package com.softepen.updater

import java.io.File

data class UpdateManifest(
    val version: String,
    val versionCode: Int,
    val apkUrl: String,
    val sha256: String?,
    val appId: String? = null
)

data class UpdateConfig(
    val manifestUrl: String,
    val currentVersionCode: Int
)

enum class DownloadStatus { IDLE, DOWNLOADING, VERIFYING, VERIFIED, FAILED }

enum class ErrorKind { CHECK_FAILED, DOWNLOAD_FAILED, HASH_MISMATCH, SIGNATURE_MISMATCH }

enum class CheckOutcome { UP_TO_DATE, UPDATE_AVAILABLE, FAILED }

data class UpdateState(
    val isChecking: Boolean = false,
    val manifest: UpdateManifest? = null,
    val updateAvailable: Boolean = false,
    val downloadStatus: DownloadStatus = DownloadStatus.IDLE,
    val downloadProgress: Float = 0f,
    val downloadedFile: File? = null,
    val errorKind: ErrorKind? = null,
    /** Incremented after every finished check, so UI can react to each check even when the outcome repeats. */
    val checkRound: Int = 0,
    val lastCheck: CheckOutcome? = null
)
