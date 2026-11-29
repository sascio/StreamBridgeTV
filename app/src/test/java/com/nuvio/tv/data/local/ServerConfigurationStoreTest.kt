package com.nuvio.tv.data.local

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.BuildConfig
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ServerConfigurationStoreTest {

    @Test
    fun `official configuration disables tv login and watch party when keys are blank`() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getBoolean(any(), any()) } returns false
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns prefs

        val store = ServerConfigurationStore(context)
        val config = store.loadActive()

        val expectedConfigured =
            BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()
        assertFalse(config.isCustom)
        assertEquals(expectedConfigured, config.isConfigured)
        assertEquals(expectedConfigured, config.capabilities.tvLogin)
        assertEquals(expectedConfigured, config.capabilities.watchParty)
    }
}
