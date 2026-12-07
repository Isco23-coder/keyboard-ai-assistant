package com.zarni.sskeyboard

/**
 * A word list with how often each word is used (English: FrequencyWords by Hermit Dave, MIT;
 * Burmese: myWord by Ye Kyaw Thu, MIT). Lines are "word<TAB>count".
 */
class WordList(lines: Sequence<String>) {
    private val freq = HashMap<String, Int>()
    private val sorted: Array<String>

    init {
        for (l in lines) {
            val tab = l.indexOf('\t'); if (tab <= 0) continue
            val n = l.substring(tab + 1).trim().toIntOrNull() ?: continue
            freq[l.substring(0, tab)] = n
        }
        sorted = freq.keys.toTypedArray().also { it.sort() }
    }

    operator fun contains(w: String) = w in freq
    fun count(w: String) = freq[w] ?: 0

    /** The most used words that start with [prefix], most used first. */
    fun complete(prefix: String, n: Int): List<String> {
        if (prefix.isEmpty()) return emptyList()
        var lo = sorted.binarySearch(prefix).let { if (it < 0) -it - 1 else it }
        val best = ArrayList<String>()
        while (lo < sorted.size && sorted[lo].startsWith(prefix)) {
            val w = sorted[lo++]
            best.add(w)
            if (best.size > n * 8) { best.sortByDescending { count(it) }; while (best.size > n) best.removeAt(best.size - 1) }
        }
        return best.sortedByDescending { count(it) }.take(n)
    }

    /** Known words one typo away from [w] (a letter missing, extra, wrong or swapped), most used first. */
    fun corrections(w: String, n: Int, letters: String = "abcdefghijklmnopqrstuvwxyz'"): List<String> {
        val out = HashSet<String>()
        for (i in 0..w.length) {
            if (i < w.length) out.add(w.removeRange(i, i + 1))
            if (i < w.length - 1) out.add(w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2))
            for (c in letters) {
                if (i < w.length) out.add(w.substring(0, i) + c + w.substring(i + 1))
                out.add(w.substring(0, i) + c + w.substring(i))
            }
        }
        out.remove(w)
        return out.filter { it in freq }.sortedByDescending { count(it) }.take(n)
    }
}

/** What the suggestion bar shows, and how many characters before the cursor a pick replaces. */
/** [words] are in the order shown, left to right; the best guess is in the middle. */
data class Suggestions(val words: List<String>, val replace: Int, val addSpace: Boolean) {
    companion object { val NONE = Suggestions(emptyList(), 0, false) }
}

object Suggest {
    private fun isLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '\''

    /**
     * English, like Samsung: the word being typed on the left, the best guess in the middle, the next
     * guess on the right. Guesses are completions of the word, or fixes if it isn't a known word.
     */
    fun english(dict: WordList, before: CharSequence): Suggestions {
        var i = before.length
        while (i > 0 && isLetter(before[i - 1])) i--
        val typed = before.substring(i)
        if (typed.isEmpty() || typed.all { it == '\'' }) return Suggestions.NONE
        val low = typed.lowercase()
        // Fixes for unknown words; for known ones only a missing apostrophe ("im" -> "I'm", "dont" -> "don't").
        val fixes = dict.corrections(low, 50).filter { low !in dict || it.replace("'", "") == low }.take(3)
        val guesses = (fixes + dict.complete(low, 4)).distinct().filter { it != low }
            .sortedByDescending { dict.count(it) }
        val picks = guesses.take(2).map { matchCase(it, typed) }
        if (picks.isEmpty()) return Suggestions(listOf(typed), typed.length, true)
        return Suggestions(listOf(typed) + picks, typed.length, true)
    }

    private fun matchCase(w: String, typed: String): String = when {
        w == "i" || w.startsWith("i'") -> "I" + w.substring(1)
        typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> w.uppercase()
        typed[0].isUpperCase() -> w.replaceFirstChar { it.uppercase() }
        else -> w
    }

    private fun isMyanmar(c: Char) = c in '\u1000'..'\u109F'
    private fun isConsonant(c: Char) = c in '\u1000'..'\u1021' || c in '\u1023'..'\u102A' || c == '\u103F' || c in '\u104C'..'\u104F'

    /**
     * Burmese has no spaces between words, so the word being typed is the longest ending of the text
     * (starting at a syllable) that some known word begins with. Suggests the most used such words.
     */
    fun burmese(dict: WordList, before: CharSequence): Suggestions {
        var start = before.length
        while (start > 0 && isMyanmar(before[start - 1]) && before[start - 1] != '\u104B' && before[start - 1] != '\u104A') start--
        val run = before.substring(start)
        if (run.isEmpty()) return Suggestions.NONE
        // syllable starts: a consonant not followed by ် or ္ (those close a syllable) and not stacked under ္
        val starts = run.indices.filter { j ->
            isConsonant(run[j]) && run.getOrNull(j + 1) != '\u103A' && run.getOrNull(j + 1) != '\u1039' && run.getOrNull(j - 1) != '\u1039'
        }
        for (s in starts) {                       // earliest start = longest ending first
            val piece = run.substring(s)
            val words = dict.complete(piece, 4).filter { it != piece }
            if (words.isNotEmpty()) {
                val w = words.take(3)   // shown best in the middle, like Samsung
                val shown = listOfNotNull(w.getOrNull(1), w[0], w.getOrNull(2))
                return Suggestions(shown, piece.length, false)
            }
        }
        return Suggestions.NONE
    }
}

/** The two word lists, read from the app's assets once, off the main thread. */
object Dicts {
    @Volatile var en: WordList? = null; private set
    @Volatile var my: WordList? = null; private set

    fun load(ctx: android.content.Context) {
        if (en != null && my != null) return
        synchronized(this) {
            fun read(name: String) = ctx.assets.open(name).bufferedReader(Charsets.UTF_8).useLines { WordList(it) }
            if (en == null) en = read("words_en.txt")
            if (my == null) my = read("words_my.txt")
        }
    }
}
