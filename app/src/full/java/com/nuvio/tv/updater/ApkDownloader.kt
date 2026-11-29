package com.nuvio.tv.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApkDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    private val httpsOnlyClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                if (!request.url.isHttps) {
                    throw SecurityException("Insecure HTTP update redirect blocked: ${request.url}")
                }
                chain.proceed(request)
            }
            .build()
    }

    suspend fun download(
        url: String,
        destinationFile: File,
        expectedSizeBytes: Long? = null,
        expectedSha256: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val validatedUrl = UpdateValidation.requireHttpsUrl(url)
            val normalizedSha256 = UpdateValidation.normalizeSha256Digest(expectedSha256)
                ?: throw SecurityException("Missing SHA-256 digest for APK download")

            val parent = destinationFile.parentFile
            parent?.mkdirs()
            val stagingFile = File(parent ?: File("."), "${destinationFile.name}.part")
            if (stagingFile.exists()) stagingFile.delete()

            val request = Request.Builder()
                .url(validatedUrl)
                .build()

            try {
                httpsOnlyClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("Download failed: HTTP ${response.code}")
                    }

                    val body = response.body ?: error("Empty download body")
                    val total = body.contentLength().takeIf { it > 0 }
                    if (total != null && total > UpdateValidation.MAX_APK_BYTES) {
                        throw SecurityException("Update APK exceeds maximum allowed size: $total bytes")
                    }
                    if (expectedSizeBytes != null && expectedSizeBytes > 0L && total != null && total != expectedSizeBytes) {
                        throw SecurityException("Content-Length ($total) does not match expected asset size ($expectedSizeBytes)")
                    }

                    val digest = MessageDigest.getInstance("SHA-256")
                    body.byteStream().use { input ->
                        FileOutputStream(stagingFile).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var downloaded = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                downloaded += read
                                if (downloaded > UpdateValidation.MAX_APK_BYTES) {
                                    throw SecurityException("Downloaded APK exceeded maximum allowed size")
                                }
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                                onProgress(downloaded, total)
                            }
                            output.fd.sync()
                        }
                    }

                    val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha256.equals(normalizedSha256, ignoreCase = true)) {
                        throw SecurityException(
                            "Downloaded APK SHA-256 mismatch: expected $normalizedSha256, got $actualSha256"
                        )
                    }
                }

                UpdateValidation.verifyDownloadedApk(
                    file = stagingFile,
                    expectedSizeBytes = expectedSizeBytes,
                    expectedSha256 = normalizedSha256
                )

                if (destinationFile.exists() && !destinationFile.delete()) {
                    throw SecurityException("Could not replace existing update APK")
                }
                try {
                    Files.move(
                        stagingFile.toPath(),
                        destinationFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: Exception) {
                    if (!stagingFile.renameTo(destinationFile)) {
                        throw SecurityException("Failed to move verified APK into place")
                    }
                }
                destinationFile
            } catch (t: Throwable) {
                stagingFile.delete()
                throw t
            }
        }
    }
}
