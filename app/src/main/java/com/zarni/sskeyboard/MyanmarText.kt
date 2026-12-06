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
}
