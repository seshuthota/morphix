package com.morphix.core.model

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TitleWordsTest {

    @Test
    fun `a word is not found inside another word`() {
        assertFalse(TitleWords.mentions("Quantum physics explained again", "AI"))
        assertFalse(TitleWords.mentions("New software", "war"))
        assertFalse(TitleWords.mentions("Warsaw by night", "war"))
        assertTrue(TitleWords.mentions("Explained: what AI does", "ai"))
    }

    @Test
    fun `case, plurals, punctuation and phrases do not matter`() {
        assertTrue(TitleWords.mentions("WAR in space", "war"))
        assertTrue(TitleWords.mentions("Big SPOILERS ahead", "spoiler"))
        assertTrue(TitleWords.mentions("(AI)-made?", " AI "))
        assertTrue(TitleWords.mentions("AI's next year", "AI"))
        assertTrue(TitleWords.mentions("Intro to machine learning", "Machine Learning"))
        assertFalse(TitleWords.mentions("Anything", " "))
    }

    @Test
    fun `a term may end in a sign`() {
        assertTrue(TitleWords.mentions("C++ in an hour", "c++"))
        assertTrue(TitleWords.mentions("What C++26 brings", "c++"))
        assertTrue(TitleWords.mentions("Great pan #ad", "#ad"))
        assertFalse(TitleWords.mentions("Great pan #adventure", "#ad"))
    }

    @Test
    fun `scripts without spaces match anywhere, others by word`() {
        assertTrue(TitleWords.mentions("日本の政治を解説", "政治"))
        assertTrue(TitleWords.mentions("最新AI搭載カメラ", "AI"))
        assertTrue(TitleWords.mentions("오늘의 정치를 말하다", "정치"))
        assertTrue(TitleWords.mentions("Новости ПОЛИТИКА", "политика"))
        assertFalse(TitleWords.mentions("रामायण", "राम"))
        assertTrue(TitleWords.mentions("जय राम", "राम"))
    }
}
