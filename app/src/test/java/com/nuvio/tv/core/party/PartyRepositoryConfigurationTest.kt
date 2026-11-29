package com.nuvio.tv.core.party

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import io.github.jan.supabase.realtime.Realtime
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PartyRepositoryConfigurationTest {

    @Test
    fun `watch party stays unavailable and does not query backend when server is unconfigured`() = runTest {
        val api = mockk<PartyApi>(relaxed = true)
        val realtime = mockk<Realtime>(relaxed = true)
        val authManager = mockk<AuthManager>(relaxed = true) {
            every { authState } returns MutableStateFlow(AuthState.SignedOut)
        }
        val profileManager = mockk<ProfileManager>(relaxed = true) {
            every { profiles } returns MutableStateFlow(emptyList())
            every { activeProfileId } returns MutableStateFlow(1)
        }
        val avatarRepository = mockk<AvatarRepository>(relaxed = true)
        val syncClientIdentity = mockk<SyncClientIdentity>(relaxed = true)

        val unconfigured = ServerConfiguration(
            backendUrl = "",
            publishableKey = "",
            capabilities = ServerCapabilities(
                emailPasswordAuth = false,
                tvLogin = true,
                watchParty = true
            ),
            isCustom = false
        )

        val repository = PartyRepository(
            api = api,
            realtime = realtime,
            authManager = authManager,
            profileManager = profileManager,
            avatarRepository = avatarRepository,
            syncClientIdentity = syncClientIdentity,
            serverConfiguration = unconfigured
        )

        assertFalse(repository.available.value)
        repository.refreshAvailability()
        val preview = repository.preview("ABCD")
        val createError = repository.create(
            PartyMedia(
                type = "movie",
                metaId = "tt0133093",
                metaType = "movie",
                title = "The Matrix"
            )
        )

        assertEquals("unavailable", preview.error)
        assertEquals(PartyError.Unavailable, createError)
        coVerify(exactly = 0) { api.enabled() }
        coVerify(exactly = 0) { api.preview(any()) }
        coVerify(exactly = 0) { api.create(any(), any(), any()) }
    }
}
