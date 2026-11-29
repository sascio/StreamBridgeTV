package com.nuvio.tv.updater

import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateValidationTest {

    @Test
    fun `requireHttpsUrl accepts https and rejects http or blank`() {
        assertEquals(
            "https://github.com/sascio/StreamBridgeTV/releases/download/v1.0.0/app.apk",
            UpdateValidation.requireHttpsUrl("  https://github.com/sascio/StreamBridgeTV/releases/download/v1.0.0/app.apk  ")
        )
        assertThrows(IllegalArgumentException::class.java) {
            UpdateValidation.requireHttpsUrl("http://github.com/app.apk")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateValidation.requireHttpsUrl("   ")
        }
    }

    @Test
    fun `normalizeSha256Digest strips prefix and enforces 64 hex chars`() {
        val hex = "a".repeat(64)
        assertEquals(hex, UpdateValidation.normalizeSha256Digest("sha256:${"A".repeat(64)}"))
        assertEquals(hex, UpdateValidation.normalizeSha256Digest("SHA256-$hex"))
        assertEquals(hex, UpdateValidation.normalizeSha256Digest(" $hex "))
        assertNull(UpdateValidation.normalizeSha256Digest("md5:$hex"))
        assertNull(UpdateValidation.normalizeSha256Digest("abc"))
    }

    @Test
    fun `findChecksumAsset prefers per-apk sha256 over shared manifest`() {
        val assets = listOf(
            GitHubAssetDto(name = "SHA256SUMS.txt", browserDownloadUrl = "https://example.com/SHA256SUMS.txt"),
            GitHubAssetDto(name = "StreamBridge.apk.sha256", browserDownloadUrl = "https://example.com/StreamBridge.apk.sha256")
        )
        assertEquals(
            "StreamBridge.apk.sha256",
            UpdateValidation.findChecksumAsset(assets, "StreamBridge.apk")?.name
        )
        assertEquals(
            "SHA256SUMS.txt",
            UpdateValidation.findChecksumAsset(listOf(assets.first()), "StreamBridge.apk")?.name
        )
    }

    @Test
    fun `parseSha256Sums matches single digest and multi-line manifest`() {
        val digestA = "a".repeat(64)
        val digestB = "b".repeat(64)
        assertEquals(digestA, UpdateValidation.parseSha256Sums("$digestA\n", "StreamBridge.apk"))
        val multi = """
            # generated checksums
            $digestA *dist/other.apk
            $digestB  StreamBridge.apk
        """.trimIndent()
        assertEquals(digestB, UpdateValidation.parseSha256Sums(multi, "StreamBridge.apk"))
        assertNull(UpdateValidation.parseSha256Sums(multi, "missing.apk"))
    }

    @Test
    fun `verifyDownloadedApk enforces size and sha256 digest`() {
        val tempFile = File.createTempFile("update-test", ".apk")
        try {
            val payload = "streambridge-apk-payload".toByteArray()
            tempFile.writeBytes(payload)
            val digest = UpdateValidation.sha256Hex(payload)

            UpdateValidation.verifyDownloadedApk(tempFile, payload.size.toLong(), digest)

            assertThrows(SecurityException::class.java) {
                UpdateValidation.verifyDownloadedApk(tempFile, payload.size.toLong(), "0".repeat(64))
            }
            assertThrows(SecurityException::class.java) {
                UpdateValidation.verifyDownloadedApk(tempFile, payload.size.toLong() + 1L, digest)
            }
            assertThrows(SecurityException::class.java) {
                UpdateValidation.verifyDownloadedApk(tempFile, payload.size.toLong(), null)
            }
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `verifyArchiveMetadata enforces matching package name and signers`() {
        val signer = setOf("a".repeat(64))
        UpdateValidation.verifyArchiveMetadata(
            archivePackageName = "com.streambridge.tv",
            archiveSignerDigests = signer,
            expectedPackageName = "com.streambridge.tv",
            installedSignerDigests = signer
        )

        assertThrows(SecurityException::class.java) {
            UpdateValidation.verifyArchiveMetadata(
                archivePackageName = "com.attacker.tv",
                archiveSignerDigests = signer,
                expectedPackageName = "com.streambridge.tv",
                installedSignerDigests = signer
            )
        }
        assertThrows(SecurityException::class.java) {
            UpdateValidation.verifyArchiveMetadata(
                archivePackageName = "com.streambridge.tv",
                archiveSignerDigests = setOf("b".repeat(64)),
                expectedPackageName = "com.streambridge.tv",
                installedSignerDigests = signer
            )
        }
        assertThrows(SecurityException::class.java) {
            UpdateValidation.verifyArchiveMetadata(
                archivePackageName = "com.streambridge.tv",
                archiveSignerDigests = emptySet(),
                expectedPackageName = "com.streambridge.tv",
                installedSignerDigests = signer
            )
        }
    }
}
