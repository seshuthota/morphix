package com.morphix.data.youtube

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/**
 * NewPipe's configuration is process global, so it is initialized exactly once from the
 * device locale. Call [ensureInitialized] from Application.onCreate.
 */
@Singleton
class NewPipeInitializer @Inject constructor(
    private val downloader: NewPipeDownloader,
) {
    private val mutex = Mutex()
    private var initialized = false

    suspend fun ensureInitialized(locale: Locale = Locale.getDefault()) {
        if (initialized) return
        mutex.withLock {
            if (initialized) return@withLock
            val localization = Localization.fromLocale(locale)
            val country = localization.countryCode
            NewPipe.init(
                downloader,
                localization,
                if (country.isNullOrEmpty()) ContentCountry.DEFAULT else ContentCountry(country),
            )
            initialized = true
        }
    }

    /** Blocking variant for the Application, where no coroutine scope exists yet. */
    fun initializeNow(locale: Locale = Locale.getDefault()) {
        if (initialized) return
        val localization = Localization.fromLocale(locale)
        val country = localization.countryCode
        NewPipe.init(
            downloader,
            localization,
            if (country.isNullOrEmpty()) ContentCountry.DEFAULT else ContentCountry(country),
        )
        initialized = true
    }
}
