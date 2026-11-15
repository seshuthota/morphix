package com.morphix.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.morphix.agent.ChatModel
import com.morphix.agent.ChatReply
import com.morphix.agent.ChatRequest
import com.morphix.agent.ModelException
import com.morphix.agent.ModelProfile
import com.morphix.agent.OpenAiCompatChatModel
import com.morphix.agent.ScriptedChatModel
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Encrypts the API key at rest. An interface so the store is testable without a real Keystore. */
interface SecretBox {
    fun seal(plain: String): String

    /** Null when the text cannot be opened (restored backup, wiped Keystore). */
    fun open(sealed: String): String?
}

/** AES-GCM with a key that never leaves the Android Keystore. */
class KeystoreSecretBox : SecretBox {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    override fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    override fun open(sealed: String): String? = runCatching {
        val (iv, data) = sealed.split(":", limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "morphix_model_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/** What the UI may know about the configured model. The key itself is never exposed. */
data class ModelSettings(
    val baseUrl: String = "",
    val model: String = "",
    val hasKey: Boolean = false,
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()

    /** Host only, for the "where do my requests go" line. */
    val host: String get() = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull() ?: baseUrl
}

/**
 * The one model profile (plan P6: provider profiles; a list of them comes later). Base URL and
 * model name are stored in plain preferences; the key is stored only encrypted by [SecretBox].
 * The preferences file is excluded from backups. Nothing here is ever logged.
 */
class ModelProfileStore(context: Context, private val box: SecretBox = KeystoreSecretBox()) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<ModelSettings> = _settings

    /** [apiKey] null keeps the stored key; blank removes it (local models need none). */
    fun save(baseUrl: String, model: String, apiKey: String?) {
        prefs.edit().apply {
            putString(KEY_URL, baseUrl.trim())
            putString(KEY_MODEL, model.trim())
            when {
                apiKey == null -> Unit
                apiKey.isBlank() -> remove(KEY_SECRET)
                else -> putString(KEY_SECRET, box.seal(apiKey.trim()))
            }
        }.apply()
        _settings.value = read()
    }

    /** Back to the scripted stand-in; the stored key is deleted. */
    fun clear() {
        prefs.edit().clear().apply()
        _settings.value = read()
    }

    /** The full profile, key included, for the client only. Null when no model is configured. */
    fun profile(): ModelProfile? {
        val settings = read()
        if (!settings.isConfigured) return null
        val keys = prefs.getString(KEY_SECRET, null)?.let(box::open).orEmpty()
        return ModelProfile(settings.baseUrl, settings.model, ModelProfile.keys(keys))
    }

    private fun read() = ModelSettings(
        baseUrl = prefs.getString(KEY_URL, "").orEmpty(),
        model = prefs.getString(KEY_MODEL, "").orEmpty(),
        hasKey = prefs.getString(KEY_SECRET, null)?.let(box::open) != null,
    )

    private companion object {
        const val FILE = "assistant_model"
        const val KEY_URL = "baseUrl"
        const val KEY_MODEL = "model"
        const val KEY_SECRET = "apiKey"
    }
}

/** The assistant's model: the configured endpoint when there is one, otherwise the scripted stand-in. */
class ConfiguredChatModel(private val store: ModelProfileStore) : ChatModel {
    private val scripted = ScriptedChatModel()

    override suspend fun complete(request: ChatRequest): ChatReply {
        val profile = store.profile() ?: return scripted.complete(request)
        val model = OpenAiCompatChatModel(profile)
        // Small provider tiers limit tokens per minute; wait briefly instead of failing at once.
        repeat(RATE_LIMIT_RETRIES) { attempt ->
            try {
                return model.complete(request)
            } catch (e: ModelException) {
                if (e.status != 429) throw e
                delay(e.retryAfterMs ?: (RATE_LIMIT_WAIT_MS * (attempt + 1)))
            }
        }
        return model.complete(request)
    }

    private companion object {
        const val RATE_LIMIT_RETRIES = 2
        const val RATE_LIMIT_WAIT_MS = 15_000L
    }
}
