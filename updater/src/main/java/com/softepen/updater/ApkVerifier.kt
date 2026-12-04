package com.softepen.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Checks that a downloaded APK has the same package name and signing certificate as the installed app. */
internal object ApkVerifier {

    fun matchesInstalledApp(context: Context, apk: File): Boolean = runCatching {
        val manager = context.packageManager
        val downloaded = manager.getPackageArchiveInfo(apk.absolutePath, signatureFlags()) ?: return@runCatching false
        if (downloaded.packageName != context.packageName) return@runCatching false

        val installed = manager.getPackageInfo(context.packageName, signatureFlags())
        isSameSigner(fingerprints(installed), fingerprints(downloaded))
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun fingerprints(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else {
            info.signatures
        }
        return signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toHex()
        }.toSet()
    }
}
