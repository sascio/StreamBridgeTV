package com.nuvio.tv.data.repository

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.data.remote.api.UniqueContributionsApi
import com.nuvio.tv.data.remote.dto.GitHubContributorDto
import com.nuvio.tv.data.remote.dto.UniqueContributorDto
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class GitHubContributor(
    val id: String,
    val name: String,
    val githubLogin: String?,
    val avatarUrl: String?,
    val profileUrl: String?,
    val totalContributions: Int,
    val tvContributions: Int,
    val mobileContributions: Int,
    val webContributions: Int
)

@Singleton
class GitHubContributorsRepository @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val contributionsApi: UniqueContributionsApi,
    @param:Named("uniqueContributionsBaseUrl") private val contributionsBaseUrl: String,
    private val gitHubReleaseApi: GitHubReleaseApi? = null
) {

    suspend fun getContributors(): Result<List<GitHubContributor>> = runCatching {
        if (contributionsBaseUrl.isBlank()) {
            val api = gitHubReleaseApi
                ?: error(appContext.getString(com.nuvio.tv.R.string.contributors_error_api_not_configured))
            val ghResponse = api.getContributors(BuildConfig.GITHUB_OWNER, BuildConfig.GITHUB_REPO)
            if (ghResponse.code() == 404) {
                return@runCatching emptyList()
            }
            if (!ghResponse.isSuccessful) {
                error(appContext.getString(com.nuvio.tv.R.string.contributors_error_api_http, ghResponse.code()))
            }
            return@runCatching ghResponse.body()
                .orEmpty()
                .mapIndexedNotNull { index, dto -> dto.toContributor(index) }
                .sortedWith(
                    compareByDescending<GitHubContributor> { it.totalContributions }
                        .thenBy { it.name.lowercase() }
                )
        }

        val response = contributionsApi.getUniqueContributions()
        if (!response.isSuccessful) {
            error(appContext.getString(com.nuvio.tv.R.string.contributors_error_api_http, response.code()))
        }

        response.body()
            ?.contributors
            .orEmpty()
            .mapIndexedNotNull { index, contributor -> contributor.toContributor(index) }
            .sortedWith(
                compareByDescending<GitHubContributor> { it.totalContributions }
                    .thenByDescending { it.tvContributions }
                    .thenByDescending { it.mobileContributions }
                    .thenByDescending { it.webContributions }
                    .thenBy { it.name.lowercase() }
            )
    }

    private fun GitHubContributorDto.toContributor(index: Int): GitHubContributor? {
        val normalizedLogin = login?.trim().orEmpty()
        val count = contributions ?: 0
        if (normalizedLogin.isBlank() || count <= 0 || type.equals("Bot", ignoreCase = true)) {
            return null
        }
        val normalizedProfile = htmlUrl?.trim()?.takeIf { it.isNotBlank() }
        return GitHubContributor(
            id = normalizedProfile ?: "$normalizedLogin|$index",
            name = normalizedLogin,
            githubLogin = normalizedLogin,
            avatarUrl = avatarUrl?.trim()?.takeIf { it.isNotBlank() },
            profileUrl = normalizedProfile,
            totalContributions = count,
            tvContributions = count,
            mobileContributions = 0,
            webContributions = 0
        )
    }

    private fun UniqueContributorDto.toContributor(index: Int): GitHubContributor? {
        val normalizedName = name?.trim().orEmpty()
        val normalizedTotal = total ?: 0
        if (normalizedName.isBlank() || normalizedTotal <= 0) return null

        val normalizedProfile = profile?.takeIf { it.isNotBlank() }

        return GitHubContributor(
            id = normalizedProfile ?: "$normalizedName|$index",
            name = normalizedName,
            githubLogin = normalizedProfile?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
            avatarUrl = avatar?.takeIf { it.isNotBlank() },
            profileUrl = normalizedProfile,
            totalContributions = normalizedTotal,
            tvContributions = tv ?: 0,
            mobileContributions = mobile ?: 0,
            webContributions = web ?: 0
        )
    }
}
