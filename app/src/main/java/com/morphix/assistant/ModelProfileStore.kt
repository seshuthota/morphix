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
import com.morphix.agent.ProbeReport
import com.morphix.agent.ScriptedChatModel
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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

/** One saved endpoint, as the UI may see it. The key itself is never exposed. */
data class ModelProfileSettings(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val hasKey: Boolean,
    /** What the last capability probe measured, if any. */
    val probe: ProbeReport? = null,
) {
    /** A short name for the list; falls back to the model, then the host. */
    val label: String get() = name.ifBlank { model.ifBlank { host } }

    /** Host only, for the "where do my requests go" line. */
    val host: String get() = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull() ?: baseUrl

    val isConfigured: Boolean get() = baseUrl.isNotBlank() && model.isNotBlank()
}

/**
 * The saved model profiles and which one is active (plan P6: a list of profiles, a capability
 * probe and a local endpoint). A null [activeId] means the scripted stand-in.
 *
 * Base URLs, names and probe results are plain preferences; every API key is stored only sealed by
 * [SecretBox]. The preferences file is excluded from backups. Nothing here is ever logged.
 */
class ModelProfileStore(context: Context, private val box: SecretBox = KeystoreSecretBox()) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<ModelSettings> = _settings

    /**
     * Adds a profile ([id] null) or updates one, and makes a new one active. [apiKey] null keeps
     * the stored key; blank removes it (local models need none). Returns the profile id.
     */
    @Synchronized
    fun saveProfile(id: String?, name: String, baseUrl: String, model: String, apiKey: String?): String {
        val file = load()
        val existing = id?.let { pid -> file.profiles.firstOrNull { it.id == pid } }
        val pid = existing?.id ?: newId(file.profiles.map { it.id }.toSet())
        val sealedKey = when {
            apiKey == null -> existing?.sealedKey
            apiKey.isBlank() -> null
            else -> box.seal(apiKey.trim())
        }
        val record = ProfileRecord(
            id = pid,
            name = name.trim().ifEmpty { model.trim() },
            baseUrl = baseUrl.trim(),
            model = model.trim(),
            sealedKey = sealedKey,
            // A probe describes one endpoint and model; an edit that changes either needs a new one.
            probe = existing?.probe?.takeIf { existing.baseUrl == baseUrl.trim() && existing.model == model.trim() },
        )
        val profiles = if (existing == null) file.profiles + record else file.profiles.map { if (it.id == pid) record else it }
        write(file.copy(activeId = if (existing == null) pid else file.activeId, profiles = profiles))
        return pid
    }

    /** Picks the active profile; null goes back to the scripted stand-in. Unknown ids are ignored. */
    @Synchronized
    fun select(id: String?) {
        val file = load()
        if (id != null && file.profiles.none { it.id == id }) return
        write(file.copy(activeId = id))
    }

    /** Deletes a profile and its key. Removing the active profile falls back to the scripted model. */
    @Synchronized
    fun remove(id: String) {
        val file = load()
        write(file.copy(activeId = if (file.activeId == id) null else file.activeId, profiles = file.profiles.filterNot { it.id == id }))
    }

    /** Records the result of [CapabilityProbe] for one profile. */
    @Synchronized
    fun setProbe(id: String, probe: ProbeReport?) {
        val file = load()
        write(file.copy(profiles = file.profiles.map { if (it.id == id) it.copy(probe = probe) else it }))
    }

    /** The active profile, key included, for the client only. Null when the scripted model is active. */
    fun profile(): ModelProfile? = profile(load().activeId)

    /** A specific profile by id, key included, for the client and the probe only. */
    fun profile(id: String?): ModelProfile? {
        if (id == null) return null
        val record = load().profiles.firstOrNull { it.id == id } ?: return null
        if (record.baseUrl.isBlank() || record.model.isBlank()) return null
        val keys = record.sealedKey?.let(box::open).orEmpty()
        return ModelProfile(record.baseUrl, record.model, ModelProfile.keys(keys))
    }

    private fun read(): ModelSettings = settingsOf(load())

    @Synchronized
    private fun load(): ProfileFile {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw != null) {
            return runCatching { Json.decodeFromString(ProfileFile.serializer(), raw) }.getOrElse { ProfileFile() }
        }
        // One profile was stored as three plain keys before the list existed; adopt it once.
        val oldUrl = prefs.getString(KEY_URL, "").orEmpty()
        val oldModel = prefs.getString(KEY_MODEL, "").orEmpty()
        if (oldUrl.isBlank() || oldModel.isBlank()) return ProfileFile()
        val record = ProfileRecord(
            id = newId(emptySet()),
            name = "",
            baseUrl = oldUrl,
            model = oldModel,
            sealedKey = prefs.getString(KEY_SECRET, null),
        )
        val file = ProfileFile(activeId = record.id, profiles = listOf(record))
        // Persist here, not through write(): load() runs in the property initializer too.
        persist(file)
        prefs.edit().remove(KEY_URL).remove(KEY_MODEL).remove(KEY_SECRET).apply()
        return file
    }

    @Synchronized
    private fun write(file: ProfileFile) {
        persist(file)
        _settings.value = settingsOf(file)
    }

    private fun persist(file: ProfileFile) {
        prefs.edit().putString(KEY_PROFILES, Json.encodeToString(ProfileFile.serializer(), file)).apply()
    }

    private fun settingsOf(file: ProfileFile) = ModelSettings(
        profiles = file.profiles.map { record ->
            ModelProfileSettings(
                id = record.id,
                name = record.name,
                baseUrl = record.baseUrl,
                model = record.model,
                hasKey = record.sealedKey?.let(box::open) != null,
                probe = record.probe,
            )
        },
        activeId = file.activeId,
    )

    private fun newId(taken: Set<String>): String {
        while (true) {
            val id = "p" + UUID.randomUUID().toString().replace("-", "").take(10)
            if (id !in taken) return id
        }
    }

    @Serializable
    private data class ProfileRecord(
        val id: String,
        val name: String = "",
        val baseUrl: String,
        val model: String,
        val sealedKey: String? = null,
        val probe: ProbeReport? = null,
    )

    @Serializable
    private data class ProfileFile(
        val activeId: String? = null,
        val profiles: List<ProfileRecord> = emptyList(),
    )

    private companion object {
        const val FILE = "assistant_model"
        const val KEY_PROFILES = "profiles"

        // Pre-list keys, read once by load() and then removed.
        const val KEY_URL = "baseUrl"
        const val KEY_MODEL = "model"
        const val KEY_SECRET = "apiKey"
    }
}

/** What the model dialog and the sheet show: the saved profiles and the active one. */
data class ModelSettings(
    val profiles: List<ModelProfileSettings> = emptyList(),
    val activeId: String? = null,
) {
    val active: ModelProfileSettings? get() = profiles.firstOrNull { it.id == activeId }

    val isConfigured: Boolean get() = active != null

    /** Shown in the sheet: which model answers, or that it is the scripted stand-in. */
    val modelNote: String
        get() = active?.let { "${it.model} via ${it.host}" } ?: "Scripted demo, not a real AI model"
}

/** The assistant's model: the active profile when there is one, otherwise the scripted stand-in. */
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
