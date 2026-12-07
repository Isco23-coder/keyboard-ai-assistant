package com.zarni.sskeyboard

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SuggestTest {
    companion object {
        private fun load(name: String) = WordList(File("src/main/assets/$name").readLines().asSequence())
        val en by lazy { load("words_en.txt") }
        val my by lazy { load("words_my.txt") }
    }

    @Test fun completesEnglish() {
        val s = Suggest.english(en, "I said hel")
        assertEquals("hel", s.words[0]); assertEquals(3, s.replace); assertTrue(s.addSpace)
        assertTrue(s.words.toString(), "hello" in s.words || "help" in s.words)
    }
    @Test fun fixesTypos() {
        val s = Suggest.english(en, "teh")
        assertEquals("the", s.words[1])
    }
    @Test fun keepsCapitals() {
        assertEquals("Hello", Suggest.english(en, "Hell").words.firstOrNull { it.startsWith("Hello") })
        assertTrue(Suggest.english(en, "im").words.any { it == "I'm" })
    }
    @Test fun nothingAfterSpace() { assertTrue(Suggest.english(en, "hello ").words.isEmpty()) }

    @Test fun completesBurmeseWithoutSpaces() {
        // "နင်နေကော" : the word being typed starts at က
        val s = Suggest.burmese(my, "နင်နေကော")
        assertTrue(s.words.toString(), s.words.any { it.startsWith("ကော") || it.startsWith("နေကော") })
        assertTrue(s.replace in 3..6)
        assertFalse(s.addSpace)
    }
    @Test fun burmeseCommonWord() {
        val s = Suggest.burmese(my, "ကျေးဇူ")
        assertTrue(s.words.toString(), "ကျေးဇူး" in s.words)
    }
    @Test fun burmeseNothingAfterSentenceEnd() { assertTrue(Suggest.burmese(my, "ဟုတ်တယ်။").words.isEmpty()) }
}
