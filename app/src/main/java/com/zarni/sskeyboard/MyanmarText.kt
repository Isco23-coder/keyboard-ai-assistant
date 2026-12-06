package com.zarni.sskeyboard

/** Small Myanmar spelling helpers, matching Samsung Keyboard's auto-corrections. */
object MyanmarText {
    private const val TALL_AA_BASES = "ခဂငဒပဝ"

    /** True when "ာ" typed after [before] should become the tall "ါ" (ငါ, ပါ, ခေါ, ဒေါ်...). */
    fun wantsTallAa(before: CharSequence): Boolean {
        var i = before.length - 1
        if (i >= 0 && before[i] == 'ေ') i--          // skip ေ
        if (i < 0 || before[i] !in TALL_AA_BASES) return false
        if (i >= 1 && before[i - 1] == '္') return false // stacked lower consonant
        return true
    }

    private fun isMyanmar(c: Char) = c in '\u1000'..'\u109F' || c in '\uAA60'..'\uAA7F' || c in '\uA9E0'..'\uA9FF'

    /**
     * Burmese is written without spaces between words, but the voice model puts spaces between them.
     * Removes any whitespace that sits between two Burmese characters; spaces next to English words
     * and numbers stay.
     */
    fun removeWordSpaces(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isWhitespace() && c != '\n') {
                var j = i
                while (j < text.length && text[j].isWhitespace() && text[j] != '\n') j++
                val before = sb.lastOrNull()
                val after = text.getOrNull(j)
                if (before != null && after != null && isMyanmar(before) && isMyanmar(after)) { i = j; continue }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}
