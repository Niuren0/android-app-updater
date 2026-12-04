package com.softepen.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateRulesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val abcSha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun apk(content: String) = folder.newFile().apply { writeText(content) }

    @Test
    fun acceptsMatchingHashIgnoringCaseAndWhitespace() {
        val file = apk("abc")
        assertTrue(matchesSha256(file, abcSha256))
        assertTrue(matchesSha256(file, "  ${abcSha256.uppercase()}\n"))
    }

    @Test
    fun rejectsWrongOrMissingHash() {
        assertFalse(matchesSha256(apk("abd"), abcSha256))
        assertFalse(matchesSha256(apk("abc"), null))
        assertFalse(matchesSha256(apk("abc"), " "))
    }

    @Test
    fun rejectsMissingFile() {
        assertFalse(matchesSha256(folder.root.resolve("none.apk"), abcSha256))
    }

    @Test
    fun signerMustBeIdenticalAndNonEmpty() {
        assertTrue(isSameSigner(setOf("a"), setOf("a")))
        assertFalse(isSameSigner(setOf("a"), setOf("b")))
        assertFalse(isSameSigner(setOf("a"), setOf("a", "b")))
        assertFalse(isSameSigner(emptySet(), emptySet()))
    }

    @Test
    fun newWorkIsBlockedWhileDownloadIsActiveOrReady() {
        val blocking = DownloadStatus.entries.filter { it.blocksNewWork }
        assertEquals(
            listOf(DownloadStatus.DOWNLOADING, DownloadStatus.VERIFYING, DownloadStatus.VERIFIED),
            blocking
        )
    }

    @Test
    fun promptCanBeClosedExceptWhileWorking() {
        val dismissible = DownloadStatus.entries.filter { it.dismissible }
        assertEquals(
            listOf(DownloadStatus.IDLE, DownloadStatus.VERIFIED, DownloadStatus.FAILED),
            dismissible
        )
    }

    @Test
    fun fileNameCannotEscapeDownloadDirectory() {
        assertEquals("update-v1.4.0.apk", apkFileName("v1.4.0"))
        assertEquals("update-.._.._evil.apk", apkFileName("../../evil"))
    }
}
