package com.zarni.sskeyboard

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SuggestTest {
    companion object {
        private fun load(name: String) = WordList(File("src/main/assets/$name").readLines().asSequence())
        val en by lazy { load("words_en.txt") }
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
}
