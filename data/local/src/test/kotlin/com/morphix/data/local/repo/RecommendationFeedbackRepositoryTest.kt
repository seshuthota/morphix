package com.morphix.data.local.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.morphix.data.local.db.MorphixDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecommendationFeedbackRepositoryTest {
    private lateinit var database: MorphixDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, MorphixDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a dismissed video keeps its title for the undo list`() = runTest {
        val repository = RecommendationFeedbackRepositoryImpl(database.recommendationFeedbackDao())

        repository.notInterested("v1", "UC1", "A pasta video")
        repository.hideChannel("UC2", "A cooking channel")

        val feedback = repository.feedback.first()
        assertEquals(setOf("v1"), feedback.notInterested)
        assertEquals("A pasta video", feedback.notInterestedTitles["v1"])
        assertEquals("A cooking channel", feedback.hiddenChannelNames["UC2"])

        repository.restoreVideo("v1")
        val restored = repository.feedback.first()
        assertTrue(restored.notInterested.isEmpty())
        assertTrue(restored.notInterestedTitles.isEmpty())
    }
}
