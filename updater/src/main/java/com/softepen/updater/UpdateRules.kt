package com.softepen.updater

import java.io.File
import java.security.MessageDigest

/** Decision logic with no Android dependency, so it can be covered by JVM unit tests. */

internal val DownloadStatus.blocksNewWork: Boolean
    get() = this == DownloadStatus.DOWNLOADING ||
        this == DownloadStatus.VERIFYING ||
        this == DownloadStatus.VERIFIED

internal val DownloadStatus.dismissible: Boolean
    get() = this != DownloadStatus.DOWNLOADING && this != DownloadStatus.VERIFYING

/** A manifest without appId is accepted; the APK's package name is still checked after download. */
internal fun UpdateManifest.belongsTo(packageName: String): Boolean =
    appId == null || appId == packageName

internal fun apkFileName(version: String): String =
    "update-${version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"

/** A missing hash is treated as failure: the manifest must publish sha256 for updates to install. */
internal fun matchesSha256(file: File, expected: String?): Boolean {
    if (expected.isNullOrBlank() || !file.isFile) return false
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHex().equals(expected.trim(), ignoreCase = true)
}

/** Empty fingerprint sets never match, so an unreadable signature cannot pass. */
internal fun isSameSigner(installed: Set<String>, downloaded: Set<String>): Boolean =
    installed.isNotEmpty() && installed == downloaded

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
