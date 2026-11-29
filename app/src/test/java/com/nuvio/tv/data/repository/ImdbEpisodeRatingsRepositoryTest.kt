package com.nuvio.tv.data.repository

import android.util.Log
import com.nuvio.tv.data.remote.api.ImdbTapframeApi
import com.nuvio.tv.data.remote.api.SeriesGraphApi
import com.nuvio.tv.data.remote.api.SeriesGraphEpisodeRatingDto
import com.nuvio.tv.data.remote.api.SeriesGraphSeasonRatingsDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class ImdbEpisodeRatingsRepositoryTest {

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>(), any<Throwable>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `skips both apis when neither base url is configured`() = runTest {
        val imdbTapframeApi = mockk<ImdbTapframeApi>()
        val seriesGraphApi = mockk<SeriesGraphApi>()
        val repository = ImdbEpisodeRatingsRepository(
            imdbTapframeApi = imdbTapframeApi,
            seriesGraphApi = seriesGraphApi,
            primaryConfigured = false,
            fallbackConfigured = false
        )

        val ratings = repository.getEpisodeRatings(
            imdbId = "tt0903747",
            tmdbId = 1396,
            addonEpisodes = listOf(AddonEpisodeAirDate(season = 1, episode = 1, released = "2008-01-20"))
        )

        assertTrue(ratings.isEmpty())
        coVerify(exactly = 0) { imdbTapframeApi.getSeasonRatings(any()) }
        coVerify(exactly = 0) { seriesGraphApi.getSeasonRatings(any()) }
    }

    @Test
    fun `queries configured primary api and falls back only when configured`() = runTest {
        val imdbTapframeApi = mockk<ImdbTapframeApi>()
        val seriesGraphApi = mockk<SeriesGraphApi>()
        coEvery { imdbTapframeApi.getSeasonRatings("tt0903747") } returns Response.success(
            listOf(
                SeriesGraphSeasonRatingsDto(
                    episodes = listOf(
                        SeriesGraphEpisodeRatingDto(
                            seasonNumber = 1,
                            episodeNumber = 1,
                            voteAverage = 9.0,
                            airDate = "2008-01-20"
                        )
                    )
                )
            )
        )

        val repository = ImdbEpisodeRatingsRepository(
            imdbTapframeApi = imdbTapframeApi,
            seriesGraphApi = seriesGraphApi,
            primaryConfigured = true,
            fallbackConfigured = false
        )

        val ratings = repository.getEpisodeRatings(
            imdbId = "tt0903747",
            tmdbId = 1396,
            addonEpisodes = listOf(AddonEpisodeAirDate(season = 1, episode = 1, released = "2008-01-20"))
        )

        assertEquals(mapOf((1 to 1) to 9.0), ratings)
        coVerify(exactly = 1) { imdbTapframeApi.getSeasonRatings("tt0903747") }
        coVerify(exactly = 0) { seriesGraphApi.getSeasonRatings(any()) }
    }
}
