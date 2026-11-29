package com.nuvio.tv.core.plugin.cloudstream

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudStreamPackageValidatorTest {

    @Test
    fun `requireHttpsUrl accepts https and rejects http`() {
        assertEquals(
            "https://repo.example/ext.cs3",
            CloudStreamPackageValidator.requireHttpsUrl(" https://repo.example/ext.cs3 ")
        )
        assertThrows(IllegalArgumentException::class.java) {
            CloudStreamPackageValidator.requireHttpsUrl("http://repo.example/ext.cs3")
        }
    }

    @Test
    fun `validate rejects missing manifest, missing dex, traversal, duplicates, and hash mismatch`() {
        val digest = "a".repeat(64)

        val valid = CloudStreamPackageValidator.validate(
            entryNames = listOf("manifest.json", "classes.dex"),
            manifestPluginClassName = "com.example.DemoPlugin",
            expectedHash = "sha256:$digest",
            actualSha256Hex = digest
        )
        assertTrue(valid is CloudStreamPackageValidator.ValidationResult.Valid)

        val mismatch = CloudStreamPackageValidator.validate(
            entryNames = listOf("manifest.json", "classes.dex"),
            manifestPluginClassName = "com.example.DemoPlugin",
            expectedHash = "b".repeat(64),
            actualSha256Hex = digest
        )
        assertEquals(
            CloudStreamPackageValidator.Rejection.HASH_MISMATCH,
            (mismatch as CloudStreamPackageValidator.ValidationResult.Invalid).reason
        )

        val traversal = CloudStreamPackageValidator.validate(
            entryNames = listOf("manifest.json", "classes.dex", "../evil.so"),
            manifestPluginClassName = "com.example.DemoPlugin",
            expectedHash = null,
            actualSha256Hex = digest
        )
        assertEquals(
            CloudStreamPackageValidator.Rejection.UNSAFE_ARCHIVE_ENTRY,
            (traversal as CloudStreamPackageValidator.ValidationResult.Invalid).reason
        )

        val duplicate = CloudStreamPackageValidator.validate(
            entryNames = listOf("manifest.json", "classes.dex", "classes.dex"),
            manifestPluginClassName = "com.example.DemoPlugin",
            expectedHash = null,
            actualSha256Hex = digest
        )
        assertEquals(
            CloudStreamPackageValidator.Rejection.DUPLICATE_ARCHIVE_ENTRY,
            (duplicate as CloudStreamPackageValidator.ValidationResult.Invalid).reason
        )

        val badClass = CloudStreamPackageValidator.validate(
            entryNames = listOf("manifest.json", "classes.dex"),
            manifestPluginClassName = "com/example/Bad;Name",
            expectedHash = null,
            actualSha256Hex = digest
        )
        assertEquals(
            CloudStreamPackageValidator.Rejection.MALFORMED_PLUGIN_CLASS,
            (badClass as CloudStreamPackageValidator.ValidationResult.Invalid).reason
        )
    }

    @Test
    fun `validateArchiveFile validates real zip archive contents and expected sha256`() {
        val validCs3 = File.createTempFile("valid-plugin", ".cs3")
        val missingDexCs3 = File.createTempFile("missing-dex", ".cs3")
        try {
            ZipOutputStream(validCs3.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"pluginClassName":"com.example.TestPlugin"}""".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A))
                zos.closeEntry()
            }
            val sha = CloudStreamPackageValidator.sha256Hex(validCs3)
            val result = CloudStreamPackageValidator.validateArchiveFile(validCs3, expectedHash = sha)
            assertTrue(result is CloudStreamPackageValidator.ValidationResult.Valid)
            assertEquals(
                "com.example.TestPlugin",
                (result as CloudStreamPackageValidator.ValidationResult.Valid).pluginClassName
            )

            val wrongHash = CloudStreamPackageValidator.validateArchiveFile(validCs3, expectedHash = "0".repeat(64))
            assertEquals(
                CloudStreamPackageValidator.Rejection.HASH_MISMATCH,
                (wrongHash as CloudStreamPackageValidator.ValidationResult.Invalid).reason
            )

            ZipOutputStream(missingDexCs3.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write("""{"pluginClassName":"com.example.TestPlugin"}""".toByteArray())
                zos.closeEntry()
            }
            val missingDex = CloudStreamPackageValidator.validateArchiveFile(missingDexCs3)
            assertEquals(
                CloudStreamPackageValidator.Rejection.MISSING_DEX,
                (missingDex as CloudStreamPackageValidator.ValidationResult.Invalid).reason
            )
        } finally {
            validCs3.delete()
            missingDexCs3.delete()
        }
    }
}
