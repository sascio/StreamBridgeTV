package com.nuvio.tv.updater

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the downloaded update APK in app storage and remembers which release it belongs to, so a download made in the
 * background can be installed later, from the banner or by the idle install job.
 */
@Singleton
class UpdateDownloadStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updatePreferences: UpdatePreferences,
    private val apkDownloader: ApkDownloader
) {
    // Files storage instead of cache, which the system may clear before the update is installed.
    private val updatesDir: File get() = File(context.filesDir, "updates")

    // The banner and the background job can ask for the same download; the second one waits and reuses the file.
    private val downloadMutex = Mutex()

    fun destinationFor(update: AppUpdate): File {
        val safeName = update.assetName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(updatesDir, safeName)
    }

    /** Returns the already downloaded APK for this release, or null when it is missing, incomplete, or fails verification. */
    suspend fun downloadedFileFor(update: AppUpdate): File? {
        val (tag, path) = updatePreferences.downloadedUpdate.first() ?: return null
        if (tag != update.tag) return null
        val file = File(path)
        if (!file.exists()) return null
        val valid = runCatching {
            UpdateValidation.verifyDownloadedApk(
                file = file,
                expectedSizeBytes = update.assetSizeBytes,
                expectedSha256 = update.expectedSha256
            )
            ApkInstaller.verifyApkArchive(context, file)
        }.isSuccess
        if (!valid) {
            file.delete()
            updatePreferences.setDownloadedUpdate(null, null)
            return null
        }
        return file
    }

    /** Returns the downloaded APK when it is for a version newer than the installed one. */
    suspend fun pendingInstall(): Pair<String, File>? {
        val (tag, path) = updatePreferences.downloadedUpdate.first() ?: return null
        val file = File(path)
        if (!file.exists() || !VersionUtils.isRemoteNewer(tag, BuildConfig.VERSION_NAME)) return null
        val validArchive = runCatching { ApkInstaller.verifyApkArchive(context, file) }.isSuccess
        if (!validArchive) {
            clear()
            return null
        }
        return tag to file
    }

    suspend fun download(
        update: AppUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> }
    ): Result<File> = downloadMutex.withLock {
        downloadedFileFor(update)?.let { return@withLock Result.success(it) }
        val expectedSha256 = UpdateValidation.normalizeSha256Digest(update.expectedSha256)
            ?: return@withLock Result.failure(SecurityException("Release ${update.tag} is missing SHA-256 verification metadata"))

        val destination = destinationFor(update)
        apkDownloader.download(
            url = update.assetUrl,
            destinationFile = destination,
            expectedSizeBytes = update.assetSizeBytes,
            expectedSha256 = expectedSha256,
            onProgress = onProgress
        ).fold(
            onSuccess = { file ->
                val archiveCheck = runCatching { ApkInstaller.verifyApkArchive(context, file) }
                if (archiveCheck.isFailure) {
                    file.delete()
                    updatePreferences.setDownloadedUpdate(null, null)
                    Result.failure(archiveCheck.exceptionOrNull() ?: SecurityException("Invalid update APK archive"))
                } else {
                    updatesDir.listFiles()?.filter { it != file }?.forEach { it.delete() }
                    updatePreferences.setDownloadedUpdate(update.tag, file.absolutePath)
                    Result.success(file)
                }
            },
            onFailure = { error ->
                Result.failure(error)
            }
        )
    }

    /** Drops the downloaded APK once it is installed, outdated, or no longer wanted. */
    suspend fun clear() {
        updatesDir.deleteRecursively()
        updatePreferences.setDownloadedUpdate(null, null)
    }

    suspend fun clearIfInstalled() {
        val (tag, _) = updatePreferences.downloadedUpdate.first() ?: return
        if (!VersionUtils.isRemoteNewer(tag, BuildConfig.VERSION_NAME)) clear()
    }
}
