package com.nuvio.tv.updater

import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import java.io.File
import java.net.URI
import java.security.MessageDigest

internal object UpdateValidation {
    const val MAX_APK_BYTES = 256L * 1024L * 1024L
    const val MAX_CHECKSUM_FILE_BYTES = 64L * 1024L

    private val sha256HexRegex = Regex("^[0-9a-f]{64}$")

    fun requireHttpsUrl(url: String): String {
        val trimmed = url.trim()
        require(trimmed.isNotBlank()) { "Update URL is blank" }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("Invalid update URL: $trimmed")
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
            "Update downloads require HTTPS: $trimmed"
        }
        return trimmed
    }

    fun normalizeSha256Digest(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val hex = when {
            trimmed.startsWith("sha256:", ignoreCase = true) -> trimmed.substring("sha256:".length)
            trimmed.startsWith("sha256-", ignoreCase = true) -> trimmed.substring("sha256-".length)
            else -> trimmed
        }.trim().lowercase()
        return hex.takeIf { sha256HexRegex.matches(it) }
    }

    fun findChecksumAsset(assets: List<GitHubAssetDto>, apkAssetName: String): GitHubAssetDto? {
        val exactMatchNames = setOf(
            "$apkAssetName.sha256",
            "$apkAssetName.sha256sum"
        )
        assets.firstOrNull { asset ->
            exactMatchNames.any { it.equals(asset.name, ignoreCase = true) }
        }?.let { return it }

        val manifestNames = setOf("SHA256SUMS.txt", "SHA256SUMS", "checksums.txt")
        return assets.firstOrNull { asset ->
            manifestNames.any { it.equals(asset.name, ignoreCase = true) }
        }
    }

    fun parseSha256Sums(content: String, targetAssetName: String): String? {
        val lines = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .toList()

        for (line in lines) {
            val parts = line.split(Regex("\\s+"), limit = 2)
            val digest = normalizeSha256Digest(parts.firstOrNull()) ?: continue
            if (parts.size == 1) {
                if (lines.size == 1) return digest
                continue
            }
            val fileToken = parts[1].trim().removePrefix("*").substringAfterLast('/')
            if (fileToken.equals(targetAssetName, ignoreCase = true)) {
                return digest
            }
        }
        return null
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun verifyDownloadedApk(
        file: File,
        expectedSizeBytes: Long?,
        expectedSha256: String?
    ) {
        if (!file.exists() || !file.isFile) {
            throw SecurityException("Downloaded APK file is missing")
        }
        val length = file.length()
        if (length <= 0L || length > MAX_APK_BYTES) {
            throw SecurityException("Downloaded APK has invalid size: $length bytes")
        }
        if (expectedSizeBytes != null && expectedSizeBytes > 0L && length != expectedSizeBytes) {
            throw SecurityException(
                "Downloaded APK size mismatch: expected $expectedSizeBytes bytes, got $length bytes"
            )
        }
        val normalizedExpected = normalizeSha256Digest(expectedSha256)
            ?: throw SecurityException("Release asset is missing a SHA-256 checksum")
        val actual = sha256Hex(file)
        if (!actual.equals(normalizedExpected, ignoreCase = true)) {
            throw SecurityException(
                "Downloaded APK SHA-256 mismatch: expected $normalizedExpected, got $actual"
            )
        }
    }

    fun verifyArchiveMetadata(
        archivePackageName: String?,
        archiveSignerDigests: Set<String>,
        expectedPackageName: String,
        installedSignerDigests: Set<String>
    ) {
        if (archivePackageName != expectedPackageName) {
            throw SecurityException(
                "Update APK package name '$archivePackageName' does not match '$expectedPackageName'"
            )
        }
        if (installedSignerDigests.isEmpty() || archiveSignerDigests.isEmpty()) {
            throw SecurityException("Update APK is missing signing certificates")
        }
        if (archiveSignerDigests != installedSignerDigests) {
            throw SecurityException("Update APK signing certificate does not match installed app")
        }
    }
}
