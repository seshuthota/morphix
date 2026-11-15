package com.morphix.data.local.repo

import androidx.room.withTransaction
import com.morphix.core.model.AppSettings
import com.morphix.data.local.SettingsRepository
import com.morphix.data.local.db.MorphixDatabase
import com.morphix.data.local.db.SettingsDao
import com.morphix.data.local.db.SettingsEntity
import com.morphix.data.local.db.SettingsKeys
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val database: MorphixDatabase,
    private val dao: SettingsDao,
) : SettingsRepository {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val writeMutex = Mutex()

    override val settings: Flow<AppSettings> =
        dao.observe(SettingsKeys.APP_SETTINGS).map(::decode)

    override suspend fun update(transform: (AppSettings) -> AppSettings) =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                database.withTransaction {
                    val next = transform(decode(dao.get(SettingsKeys.APP_SETTINGS)))
                    dao.put(SettingsEntity(SettingsKeys.APP_SETTINGS, encode(next)))
                }
            }
        }

    override suspend fun set(settings: AppSettings) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            dao.put(SettingsEntity(SettingsKeys.APP_SETTINGS, encode(settings)))
        }
    }

    private fun decode(raw: String?): AppSettings {
        if (raw.isNullOrBlank()) return AppSettings()
        return runCatching { json.decodeFromString(AppSettings.serializer(), raw) }
            .getOrDefault(AppSettings())
    }

    private fun encode(settings: AppSettings): String =
        json.encodeToString(AppSettings.serializer(), settings)
}
