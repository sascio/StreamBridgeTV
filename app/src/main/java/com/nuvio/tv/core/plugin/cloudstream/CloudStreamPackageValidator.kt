package com.nuvio.tv.core.plugin.cloudstream

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Security validation rules applied to CloudStream `.cs3` archives before any
 * file is persisted or passed to `DexClassLoader`.
 */
object CloudStreamPackageValidator {

    const val MANIFEST_ENTRY = "manifest.json"
    const val DEX_ENTRY = "classes.dex"
    const val MAX_CS3_ARCHIVE_BYTES = 32L * 1024L * 1024L
    const val MAX_DECOMPRESSED_BYTES = 128L * 1024L * 1024L
    const val MAX_ARCHIVE_ENTRIES = 4096
    const val MAX_MANIFEST_BYTES = 1024 * 1024

    private val sha256HexRegex = Regex("^[0-9a-f]{64}$")
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val cs3ManifestAdapter = moshi.adapter(Cs3ManifestDto::class.java)

    @JsonClass(generateAdapter = true)
    internal data class Cs3ManifestDto(
        val pluginClassName: String? = null
    )

    enum class HashState {
        VERIFIED,
        UNVERIFIED,
        MISMATCH,
        UNVERIFIABLE
    }

    enum class Rejection {
        HASH_MISMATCH,
        HASH_UNVERIFIABLE,
        INVALID_SIZE,
        CORRUPT_ARCHIVE,
        MISSING_MANIFEST,
        MISSING_DEX,
        UNSAFE_ARCHIVE_ENTRY,
        DUPLICATE_ARCHIVE_ENTRY,
        EXCESSIVE_ENTRIES,
        EXCESSIVE_DECOMPRESSED_SIZE,
        MISSING_PLUGIN_CLASS,
        MALFORMED_PLUGIN_CLASS
    }

    sealed interface ValidationResult {
        data class Valid(val pluginClassName: String, val sha256Hex: String) : ValidationResult
        data class Invalid(val reason: Rejection, val detail: String) : ValidationResult
    }

    fun requireHttpsUrl(url: String): String {
        val trimmed = url.trim()
        require(trimmed.isNotBlank()) { "Extension URL is blank" }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("Invalid extension URL: $trimmed")
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
            "CloudStream extension downloads require HTTPS: $trimmed"
        }
        return trimmed
    }

    fun normalizeSha256(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val hex = when {
            trimmed.startsWith("sha256:", ignoreCase = true) -> trimmed.substring("sha256:".length)
            trimmed.startsWith("sha256-", ignoreCase = true) -> trimmed.substring("sha256-".length)
            else -> trimmed
        }.trim().lowercase()
        return hex.takeIf { sha256HexRegex.matches(it) }
    }

    fun hashState(expectedHash: String?, actualSha256Hex: String): HashState {
        if (expectedHash.isNullOrBlank()) return HashState.UNVERIFIED
        val normalizedExpected = normalizeSha256(expectedHash) ?: return HashState.UNVERIFIABLE
        val normalizedActual = normalizeSha256(actualSha256Hex) ?: return HashState.UNVERIFIABLE
        return if (normalizedExpected == normalizedActual) HashState.VERIFIED else HashState.MISMATCH
    }

    fun matchesExpectedHash(expectedHash: String?, actualSha256Hex: String): Boolean {
        val state = hashState(expectedHash, actualSha256Hex)
        return state == HashState.VERIFIED || state == HashState.UNVERIFIED
    }

    fun isSafeArchiveEntry(entryName: String): Boolean {
        if (entryName.isBlank()) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        if (normalized.contains("..")) return false
        if (normalized.length >= 2 && normalized[1] == ':') return false
        return true
    }

    fun isValidPluginClassName(className: String?): Boolean {
        val name = className?.trim()
        if (name.isNullOrEmpty()) return false
        if (name.startsWith('.') || name.endsWith('.')) return false
        if (name.contains("..")) return false
        if (name.any { it == '/' || it == '\\' || it == ';' || it.isWhitespace() }) return false
        return name.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '$' }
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

    fun validate(
        entryNames: List<String>,
        manifestPluginClassName: String?,
        expectedHash: String?,
        actualSha256Hex: String
    ): ValidationResult {
        when (hashState(expectedHash, actualSha256Hex)) {
            HashState.UNVERIFIABLE -> {
                return ValidationResult.Invalid(
                    Rejection.HASH_UNVERIFIABLE,
                    "Published SHA-256 could not be verified."
                )
            }
            HashState.MISMATCH -> {
                return ValidationResult.Invalid(
                    Rejection.HASH_MISMATCH,
                    "Package SHA-256 does not match the hash published by the repository."
                )
            }
            HashState.VERIFIED, HashState.UNVERIFIED -> Unit
        }

        entryNames.firstOrNull { !isSafeArchiveEntry(it) }?.let { unsafe ->
            return ValidationResult.Invalid(
                Rejection.UNSAFE_ARCHIVE_ENTRY,
                "Archive contains an unsafe entry path: $unsafe"
            )
        }
        if (entryNames.size != entryNames.toSet().size) {
            return ValidationResult.Invalid(
                Rejection.DUPLICATE_ARCHIVE_ENTRY,
                "Archive contains duplicate entry names."
            )
        }
        if (entryNames.none { it == MANIFEST_ENTRY }) {
            return ValidationResult.Invalid(
                Rejection.MISSING_MANIFEST,
                "Package has no $MANIFEST_ENTRY."
            )
        }
        if (entryNames.none { it == DEX_ENTRY }) {
            return ValidationResult.Invalid(
                Rejection.MISSING_DEX,
                "Package has no $DEX_ENTRY."
            )
        }
        if (manifestPluginClassName.isNullOrBlank()) {
            return ValidationResult.Invalid(
                Rejection.MISSING_PLUGIN_CLASS,
                "Manifest does not declare pluginClassName."
            )
        }
        if (!isValidPluginClassName(manifestPluginClassName)) {
            return ValidationResult.Invalid(
                Rejection.MALFORMED_PLUGIN_CLASS,
                "Manifest pluginClassName is not a valid class name: $manifestPluginClassName"
            )
        }
        return ValidationResult.Valid(manifestPluginClassName.trim(), actualSha256Hex.lowercase())
    }

    fun validateArchiveFile(file: File, expectedHash: String? = null): ValidationResult {
        if (!file.exists() || !file.isFile) {
            return ValidationResult.Invalid(Rejection.INVALID_SIZE, "Archive file is missing.")
        }
        val length = file.length()
        if (length <= 0L || length > MAX_CS3_ARCHIVE_BYTES) {
            return ValidationResult.Invalid(
                Rejection.INVALID_SIZE,
                "Archive size $length bytes is outside permitted bounds (1..$MAX_CS3_ARCHIVE_BYTES)."
            )
        }

        val actualHash = runCatching { sha256Hex(file) }.getOrElse {
            return ValidationResult.Invalid(Rejection.CORRUPT_ARCHIVE, "Unable to hash archive: ${it.message}")
        }

        return try {
            ZipFile(file).use { zip ->
                val entryNames = mutableListOf<String>()
                var count = 0
                var totalDecompressed = 0L
                var manifestJson: String? = null

                val entries = zip.entries()
                val buffer = ByteArray(16 * 1024)
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (++count > MAX_ARCHIVE_ENTRIES) {
                        return ValidationResult.Invalid(
                            Rejection.EXCESSIVE_ENTRIES,
                            "Archive exceeds maximum entry count ($MAX_ARCHIVE_ENTRIES)."
                        )
                    }
                    val name = entry.name
                    entryNames += name
                    if (!isSafeArchiveEntry(name)) {
                        return ValidationResult.Invalid(
                            Rejection.UNSAFE_ARCHIVE_ENTRY,
                            "Archive contains an unsafe entry path: $name"
                        )
                    }
                    if (!entry.isDirectory) {
                        if (entry.size > MAX_DECOMPRESSED_BYTES - totalDecompressed) {
                            return ValidationResult.Invalid(
                                Rejection.EXCESSIVE_DECOMPRESSED_SIZE,
                                "Archive expands beyond $MAX_DECOMPRESSED_BYTES bytes."
                            )
                        }
                        if (name == MANIFEST_ENTRY) {
                            manifestJson = readManifestBounded(zip, entry)
                                ?: return ValidationResult.Invalid(
                                    Rejection.EXCESSIVE_DECOMPRESSED_SIZE,
                                    "$MANIFEST_ENTRY exceeds $MAX_MANIFEST_BYTES bytes."
                                )
                            totalDecompressed += manifestJson.toByteArray(Charsets.UTF_8).size
                        } else {
                            zip.getInputStream(entry).use { input ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    totalDecompressed += read
                                    if (totalDecompressed > MAX_DECOMPRESSED_BYTES) {
                                        return ValidationResult.Invalid(
                                            Rejection.EXCESSIVE_DECOMPRESSED_SIZE,
                                            "Archive expands beyond $MAX_DECOMPRESSED_BYTES bytes."
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val pluginClassName = manifestJson?.let { raw ->
                    runCatching { cs3ManifestAdapter.fromJson(raw)?.pluginClassName }.getOrNull()
                }
                validate(
                    entryNames = entryNames,
                    manifestPluginClassName = pluginClassName,
                    expectedHash = expectedHash,
                    actualSha256Hex = actualHash
                )
            }
        } catch (e: Exception) {
            ValidationResult.Invalid(Rejection.CORRUPT_ARCHIVE, "Invalid .cs3 archive: ${e.message}")
        }
    }

    private fun readManifestBounded(zip: ZipFile, entry: ZipEntry): String? {
        if (entry.size > MAX_MANIFEST_BYTES) return null
        return zip.getInputStream(entry).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_MANIFEST_BYTES) return@use null
                output.write(buffer, 0, read)
            }
            output.toByteArray().decodeToString()
        }
    }
}
