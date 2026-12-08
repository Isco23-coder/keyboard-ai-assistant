package com.zarni.sskeyboard

object Codes {
    const val SHIFT = -1
    const val DEL = -2
    const val ENTER = -3
    const val SYM = -4      // ?123
    const val ABC = -5
    const val SYM2 = -6     // 1/2 -> 2/2
    const val SYM1 = -7     // 2/2 -> 1/2
    const val EMOJI = -8
    const val LANG = -9
    const val SPACE = 32
}

class Key(
    val label: String,
    val code: Int = 0,          // 0 = commit label as text
    val weight: Float = 1f,
    val popups: List<String> = emptyList(),
    val hint: String? = null,   // small corner hint (number on top row)
    val function: Boolean = false,
) {
    var l = 0f; var t = 0f; var r = 0f; var b = 0f
    fun contains(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
}

enum class Layer { LETTERS, SYMBOLS1, SYMBOLS2, NUMBER, PHONE }

object Layouts {
    // Long-press alternates, as on Samsung Keyboard.
    private val alt = mapOf(
        "a" to listOf("à", "á", "â", "ä", "æ", "ã", "å", "ā"),
        "e" to listOf("è", "é", "ê", "ë", "ē", "ė", "ę"),
        "i" to listOf("ì", "í", "î", "ï", "ī", "į"),
        "o" to listOf("ò", "ó", "ô", "ö", "œ", "ø", "ō", "õ"),
        "u" to listOf("ù", "ú", "û", "ü", "ū"),
        "c" to listOf("ç", "ć", "č"),
        "n" to listOf("ñ", "ń"),
        "s" to listOf("ß", "ś", "š"),
        "y" to listOf("ý", "ÿ"),
        "z" to listOf("ž", "ź", "ż"),
        "l" to listOf("ł"),
        "d" to listOf("ď"),
        "." to listOf(",", "?", "!", ":", ";", "…", "-", "_", "'", "\"", "@"),
        "," to listOf("\"", "'", ";", ":", "(", ")"),
        "-" to listOf("–", "—", "•"),
        "$" to listOf("€", "£", "¥", "₹", "¢", "₩"),
        "?" to listOf("¿"),
        "!" to listOf("¡"),
        "0" to listOf("°", "º", "∅"),
        "1" to listOf("¹", "½", "⅓", "¼"),
        "2" to listOf("²", "⅔"),
        "3" to listOf("³", "¾"),
        "%" to listOf("‰"),
        "=" to listOf("≠", "≈", "∞"),
    )

    private fun k(c: String, hint: String? = null) = Key(c, popups = alt[c].orEmpty(), hint = hint)

    private fun row(s: String, hints: String? = null) =
        s.mapIndexed { i, c -> k(c.toString(), hints?.getOrNull(i)?.toString()) }

    fun numberRow() = "1234567890".map { Key(it.toString(), popups = alt[it.toString()].orEmpty()) }

    private val myDigits = "၁၂၃၄၅၆၇၈၉၀"
    private fun myNumberRow() = myDigits.mapIndexed { i, c -> Key(c.toString(), popups = listOf("1234567890"[i].toString())) }
    private val myAlt = mapOf(
        "ာ" to listOf("ါ"), "သ" to listOf("ဿ"), "ည" to listOf("ဉ"), "ဤ" to listOf("ဣ"), "ဥ" to listOf("ဦ"), "၍" to listOf("၎", "၏"),
        "။" to listOf("၊", "!", "?", ":", ";", "…", "-", "\"", "'"),
        "၊" to listOf("။", ",", ".", "!", "?"))
    private fun mk(c: String) = Key(c, popups = myAlt[c].orEmpty())
    private fun myRow(s: String) = s.map { mk(it.toString()) }

    /** Myanmar Unicode letters: page 1 = common letters and vowel signs, page 2 (Shift) = the rest. */
    private fun myLetters(upper: Boolean, hints: Boolean): List<List<Key>> = if (!upper) listOf(
        // Without the number row, the top row carries Burmese digits as long-press hints (as Samsung does).
        if (hints) myRow("ဆတနမအပကငသစရ").mapIndexed { i, k -> Key(k.label, popups = k.popups, hint = myDigits.getOrNull(i)?.toString()) }
        else myRow("ဆတနမအပကငသစရ"),
        myRow("ေျိ်ွ့ြုူးယ"),
        listOf(Key("", Codes.SHIFT, 1.5f, function = true)) + myRow("ဖထခလဘညာ္") + listOf(Key("", Codes.DEL, 1.5f, function = true)))
    else listOf(
        myRow("ဇဝဂဟဒဓဗဌဥဏဈ"),
        myRow("၏ှီံဲဤ၌၍၎ဩဪ"),
        listOf(Key("", Codes.SHIFT, 1.5f, function = true)) + myRow("ဋဍဠဎဃဧ၊။") +
            listOf(Key("", Codes.DEL, 1.5f, function = true)))

    /**
     * Samsung-style number pad for fields that only take numbers (amounts, codes, PINs, dates) and a
     * phone pad for phone numbers. Apps drop the characters their field doesn't accept.
     */
    private fun numberPad(phone: Boolean, action: String): List<List<Key>> {
        fun d(c: String, pop: List<String> = emptyList()) = Key(c, popups = pop)
        fun f(c: String, pop: List<String> = emptyList()) = Key(c, popups = pop, function = true)
        val space = Key("Space", Codes.SPACE, function = true)
        val del = Key("", Codes.DEL, function = true)
        val enter = Key(action, Codes.ENTER, function = true)
        return if (phone) listOf(
            listOf(d("1"), d("2"), d("3"), f("+", listOf("-", "(", ")", "/"))),
            listOf(d("4"), d("5"), d("6"), space),
            listOf(d("7"), d("8"), d("9"), del),
            listOf(f("*", listOf(",", ";")), d("0", listOf("+")), f("#", listOf("-", "(", ")", ".", "N")), enter))
        else listOf(
            listOf(d("1"), d("2"), d("3"), f("-", listOf("+", "/", ":"))),
            listOf(d("4"), d("5"), d("6"), space),
            listOf(d("7"), d("8"), d("9"), del),
            listOf(f(","), d("0"), f(".", listOf("/", ":", "-")), enter))
    }

    fun build(layer: Layer, upper: Boolean, numberRow: Boolean, action: String, langLabel: String,
              lang: String = "EN", globe: Boolean = false): List<List<Key>> {
        if (layer == Layer.NUMBER || layer == Layer.PHONE) return numberPad(layer == Layer.PHONE, action)
        val my = lang == "MY"
        val rows = mutableListOf<List<Key>>()
        if (numberRow && layer == Layer.LETTERS) rows += if (my) myNumberRow() else numberRow()
        when (layer) {
            Layer.LETTERS -> if (my) rows += myLetters(upper, !numberRow) else {
                fun c(s: String) = if (upper) s.uppercase() else s
                val h = if (numberRow) null else "1234567890"
                rows += row(c("qwertyuiop"), h).map { if (upper) Key(it.label, 0, 1f, it.popups.map { p -> p.uppercase() }, it.hint) else it }
                rows += row(c("asdfghjkl")).map { if (upper) Key(it.label, 0, 1f, it.popups.map { p -> p.uppercase() }) else it }
                    .let { listOf(Key("", weight = 0.5f, function = true, code = 1000)) + it + listOf(Key("", weight = 0.5f, function = true, code = 1000)) }
                rows += listOf(Key("", Codes.SHIFT, 1.5f, function = true)) +
                    row(c("zxcvbnm")).map { if (upper) Key(it.label, 0, 1f, it.popups.map { p -> p.uppercase() }) else it } +
                    listOf(Key("", Codes.DEL, 1.5f, function = true))
            }
            Layer.SYMBOLS1 -> {
                rows += numberRow()
                rows += row("@#\$_&-+()/")
                rows += listOf(Key("1/2", Codes.SYM2, 1.5f, function = true)) + row("*\"':;!?") + listOf(Key("", Codes.DEL, 1.5f, function = true))
            }
            Layer.SYMBOLS2 -> {
                rows += numberRow()
                rows += row("~`|•√π÷×¶∆")
                rows += listOf(Key("2/2", Codes.SYM1, 1.5f, function = true)) + row("£¢€¥^°={}") .take(7) + listOf(Key("", Codes.DEL, 1.5f, function = true))
            }
            Layer.NUMBER, Layer.PHONE -> Unit   // returned above
        }
        val bottom = mutableListOf<Key>()
        bottom += if (layer == Layer.LETTERS) Key("!#1", Codes.SYM, 1.5f, function = true) else Key("ABC", Codes.ABC, 1.5f, function = true)
        if (globe) bottom += Key("", Codes.LANG, 1.1f, function = true)
        bottom += Key(",", popups = alt[","].orEmpty(), weight = 1.1f, function = true)
        bottom += Key(langLabel, Codes.SPACE, if (globe) 4.55f else 5.65f)
        bottom += Key(".", popups = alt["."].orEmpty(), weight = 1.1f, function = true)
        bottom += Key(action, Codes.ENTER, 1.65f, function = true)
        rows += bottom
        return rows
    }
}
