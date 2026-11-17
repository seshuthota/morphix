package com.morphix.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.morphix.agent.ProbeReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelProfileStoreTest {

    private val box = FakeSecretBox()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun prefs() = context.getSharedPreferences("assistant_model", Context.MODE_PRIVATE)

    @Test
    fun `the single profile from before the list is adopted once`() {
        prefs().edit()
            .putString("baseUrl", "https://api.example.test/v1")
            .putString("model", "old-model")
            .putString("apiKey", box.seal("old-key"))
            .apply()

        val store = ModelProfileStore(context, box)
        val settings = store.settings.value
        assertEquals(1, settings.profiles.size)
        val profile = settings.active!!
        assertEquals("old-model", profile.model)
        assertEquals("old-model", profile.label)
        assertTrue(profile.hasKey)
        assertEquals(listOf("old-key"), store.profile()!!.apiKeys)
        assertNull(prefs().getString("baseUrl", null))
        assertNull(prefs().getString("apiKey", null))

        // A second store reads the migrated list, not the removed keys.
        assertEquals(1, ModelProfileStore(context, box).settings.value.profiles.size)
    }

    @Test
    fun `a corrupt profile file is empty, not a crash`() {
        prefs().edit().putString("profiles", "{not json").apply()
        val store = ModelProfileStore(context, box)
        assertEquals(emptyList<ModelProfileSettings>(), store.settings.value.profiles)
        assertNull(store.profile())
    }

    @Test
    fun `a profile keeps its name, key and probe until it is deleted`() {
        val store = ModelProfileStore(context, box)
        val id = store.saveProfile(null, "Local Ollama", "http://192.168.1.4:11434/v1", "qwen3", null)
        store.setProbe(id, ProbeReport(toolCalling = true, jsonReliable = false, contextTokens = 3_000))

        val saved = ModelProfileStore(context, box).settings.value.active!!
        assertEquals("Local Ollama", saved.label)
        assertEquals("qwen3", saved.model)
        assertFalse(saved.hasKey)
        assertEquals(3_000, saved.probe?.contextTokens)
        assertFalse(saved.probe!!.ready)

        store.remove(id)
        assertEquals(emptyList<ModelProfileSettings>(), store.settings.value.profiles)
        assertNull(store.profile())
        assertFalse(prefs().all.values.any { it.toString().contains("qwen3") })
    }

    @Test
    fun `deleting a profile that is not active keeps the active one`() {
        val store = ModelProfileStore(context, box)
        val first = store.saveProfile(null, "One", "https://one.example/v1", "m1", "k1")
        val second = store.saveProfile(null, "Two", "https://two.example/v1", "m2", "k2")
        assertEquals(second, store.settings.value.activeId)

        store.remove(first)
        assertEquals(second, store.settings.value.activeId)
        assertEquals(listOf("k2"), store.profile()!!.apiKeys)
    }
}
