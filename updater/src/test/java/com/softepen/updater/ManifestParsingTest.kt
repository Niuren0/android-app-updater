package com.softepen.updater

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestParsingTest {

    private val full = """
        {"appId":"com.example.app","version":"v1.4.0","versionCode":18,
         "apkUrl":"https://host/app.apk","sha256":"abc","minSdk":26}
    """

    @Test
    fun readsAllFields() {
        val manifest = parseManifest(full)
        assertEquals(UpdateManifest("v1.4.0", 18, "https://host/app.apk", "abc", "com.example.app"), manifest)
    }

    @Test
    fun optionalFieldsAreNullWhenAbsent() {
        val manifest = parseManifest("""{"version":"v1","versionCode":1,"apkUrl":"u"}""")
        assertNull(manifest.sha256)
        assertNull(manifest.appId)
    }

    @Test
    fun rejectsMissingRequiredFields() {
        listOf(
            """{"versionCode":1,"apkUrl":"u"}""",
            """{"version":"v1","apkUrl":"u"}""",
            """{"version":"v1","versionCode":0,"apkUrl":"u"}""",
            """{"version":"v1","versionCode":1}"""
        ).forEach { body ->
            assertThrows(body, IllegalArgumentException::class.java) { parseManifest(body) }
        }
    }

    @Test
    fun rejectsNonJsonBody() {
        assertThrows(JSONException::class.java) { parseManifest("<html>Not found</html>") }
    }

    @Test
    fun appIdMustMatchWhenPresent() {
        val manifest = parseManifest(full)
        assertTrue(manifest.belongsTo("com.example.app"))
        assertFalse(manifest.belongsTo("com.example.other"))
        assertTrue(manifest.copy(appId = null).belongsTo("com.example.other"))
    }
}
