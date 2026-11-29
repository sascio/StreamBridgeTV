package com.nuvio.tv.updater

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import com.nuvio.tv.updater.model.AppUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

internal class NoEligibleUpdateException(channel: UpdateChannel) :
    IllegalStateException("No compatible APK release found for ${channel.storedValue} channel")

@Singleton
class UpdateRepository @Inject constructor(
    private val gitHubReleaseApi: GitHubReleaseApi,
    private val okHttpClient: OkHttpClient
) {

    suspend fun getLatestUpdate(channel: UpdateChannel): Result<AppUpdate> = withContext(Dispatchers.IO) {
        runCatching {
            val owner = BuildConfig.GITHUB_OWNER
            val repo = BuildConfig.GITHUB_REPO

            val releases = when (channel) {
                UpdateChannel.STABLE -> {
                    val response = gitHubReleaseApi.getLatestRelease(owner = owner, repo = repo)
                    if (!response.isSuccessful) {
                        error("GitHub API error: ${response.code()}")
                    }
                    listOf(response.body() ?: error("Empty GitHub release response"))
                }
                UpdateChannel.BETA -> {
                    val response = gitHubReleaseApi.getReleases(owner = owner, repo = repo)
                    if (!response.isSuccessful) {
                        error("GitHub API error: ${response.code()}")
                    }
                    response.body() ?: error("Empty GitHub release response")
                }
            }
            val releaseWithAsset = ReleaseSelector
                .eligibleReleases(releases, channel)
                .firstNotNullOfOrNull { release ->
                    AbiSelector.chooseBestApkAsset(release.assets)?.let { asset ->
                        release to asset
                    }
                }
                ?: throw NoEligibleUpdateException(channel)
            val (dto, asset) = releaseWithAsset

            val tag = dto.tagName?.takeIf { it.isNotBlank() }
                ?: dto.name?.takeIf { it.isNotBlank() }
                ?: error("Release has no tag/name")

            val assetUrl = UpdateValidation.requireHttpsUrl(asset.browserDownloadUrl)
            val expectedSha256 = resolveExpectedSha256(dto.assets, asset)
                ?: error("Release asset ${asset.name} has no verifiable SHA-256 digest")

            AppUpdate(
                tag = tag,
                title = dto.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = dto.body.orEmpty(),
                releaseUrl = dto.htmlUrl,
                assetName = asset.name,
                assetUrl = assetUrl,
                assetSizeBytes = asset.size,
                expectedSha256 = expectedSha256
            )
        }
    }

    private fun resolveExpectedSha256(
        assets: List<GitHubAssetDto>,
        apkAsset: GitHubAssetDto
    ): String? {
        UpdateValidation.normalizeSha256Digest(apkAsset.digest)?.let { return it }

        val checksumAsset = UpdateValidation.findChecksumAsset(assets, apkAsset.name) ?: return null
        val checksumUrl = runCatching {
            UpdateValidation.requireHttpsUrl(checksumAsset.browserDownloadUrl)
        }.getOrNull() ?: return null

        val checksumClient = okHttpClient.newBuilder()
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                if (!req.url.isHttps) {
                    throw SecurityException("Insecure redirect blocked for checksum download")
                }
                chain.proceed(req)
            }
            .build()

        val request = Request.Builder().url(checksumUrl).build()
        return runCatching {
            checksumClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val length = body.contentLength()
                if (length > UpdateValidation.MAX_CHECKSUM_FILE_BYTES) return@use null
                val bytes = body.source().let { source ->
                    source.request(UpdateValidation.MAX_CHECKSUM_FILE_BYTES + 1)
                    val bufferSize = source.buffer.size
                    if (bufferSize > UpdateValidation.MAX_CHECKSUM_FILE_BYTES) return@use null
                    source.readByteArray()
                }
                UpdateValidation.parseSha256Sums(bytes.decodeToString(), apkAsset.name)
            }
        }.getOrNull()
    }
}
