package com.softepen.updater

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Downloads and validates the release manifest. Throws on any failure. */
internal fun fetchManifest(url: String): UpdateManifest {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 10_000
        requestMethod = "GET"
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "android-app-updater")
    }
    try {
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            throw IllegalStateException("Manifest HTTP $code")
        }
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val version = json.optString("version")
        val apkUrl = json.optString("apkUrl")
        val versionCode = json.optInt("versionCode", 0)
        require(version.isNotBlank() && apkUrl.isNotBlank() && versionCode > 0) {
            "Invalid manifest structure"
        }
        return UpdateManifest(
            version = version,
            versionCode = versionCode,
            apkUrl = apkUrl,
            sha256 = json.optString("sha256").ifBlank { null }
        )
    } finally {
        connection.disconnect()
    }
}
