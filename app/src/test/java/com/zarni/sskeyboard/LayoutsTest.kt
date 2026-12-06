package com.zarni.sskeyboard

import org.junit.Assert.*
import org.junit.Test

class LayoutsTest {
    private fun labels(rows: List<List<Key>>, i: Int) = rows[i].filter { it.code != 1000 && it.function.not() }.joinToString("") { it.label }

    @Test fun lettersWithNumberRow() {
        val r = Layouts.build(Layer.LETTERS, false, true, "Go", "English")
        assertEquals(5, r.size)
        assertEquals("1234567890", labels(r, 0))
        assertEquals("qwertyuiop", labels(r, 1))
        assertEquals("asdfghjkl", labels(r, 2))
        assertEquals("zxcvbnm", r[3].filter { it.code == 0 }.joinToString("") { it.label })
    }
    @Test fun shiftUppercases() {
        val r = Layouts.build(Layer.LETTERS, true, true, "Go", "English")
        assertEquals("QWERTYUIOP", labels(r, 1))
        assertTrue(r[1][0].popups.isEmpty() || r[1][0].popups.all { it == it.uppercase() })
    }
    @Test fun withoutNumberRowTopRowHasHints() {
        val r = Layouts.build(Layer.LETTERS, false, false, "Go", "English")
        assertEquals(4, r.size)
        assertEquals("1", r[0][0].hint)
        assertEquals("0", r[0][9].hint)
    }
    @Test fun bottomRowHasSpaceAndAction() {
        val b = Layouts.build(Layer.LETTERS, false, true, "Send", "English").last()
        assertEquals(Codes.SPACE, b.first { it.code == Codes.SPACE }.code)
        assertEquals("Send", b.last().label)
        assertEquals(Codes.ENTER, b.last().code)
    }
    @Test fun symbolPagesSwitch() {
        val s1 = Layouts.build(Layer.SYMBOLS1, false, true, "Go", "English")
        assertTrue(s1.flatten().any { it.code == Codes.SYM2 })
        val s2 = Layouts.build(Layer.SYMBOLS2, false, true, "Go", "English")
        assertTrue(s2.flatten().any { it.code == Codes.SYM1 })
        assertTrue(s1.flatten().any { it.label == "\$" || it.label == "_" })
    }
    @Test fun accentsOnVowels() {
        val a = Layouts.build(Layer.LETTERS, false, true, "Go", "English")[2].first { it.label == "a" }
        assertTrue(a.popups.contains("é").not() && a.popups.contains("à"))
    }
}

class BurmeseLayoutTest {
    private fun letters(rows: List<List<Key>>) = rows.flatten().filter { it.code == 0 && it.label.isNotEmpty() }.joinToString("") { it.label }
    @Test fun page1HasCoreLettersAndBurmeseDigits() {
        val r = Layouts.build(Layer.LETTERS, false, true, "Go", "မြန်မာ", "MY", true)
        assertEquals("၁၂၃၄၅၆၇၈၉၀", r[0].joinToString("") { it.label })
        assertTrue(letters(r).contains("ဆတနမအပကငသစ"))
        assertEquals(Codes.LANG, r.last().first { it.code == Codes.LANG }.code)
        assertEquals(".", r.last()[r.last().size - 2].label)
    }
    @Test fun allThirtyThreeConsonantsReachable() {
        val all = letters(Layouts.build(Layer.LETTERS, false, true, "Go", "m", "MY", true)) +
                  letters(Layouts.build(Layer.LETTERS, true, true, "Go", "m", "MY", true))
        val withPopups = all + (Layouts.build(Layer.LETTERS, false, true, "Go", "m", "MY", true) +
                Layouts.build(Layer.LETTERS, true, true, "Go", "m", "MY", true)).flatten().joinToString("") { it.popups.joinToString("") }
        for (c in "ကခဂဃငစဆဇဈဉညဋဌဍဎဏတထဒဓနပဖဗဘမယရလဝသဟဠအ") assertTrue("missing $c", withPopups.contains(c))
        for (v in "ေျိ်ါ့ြုူးှီ္ံဲွဿ") assertTrue("missing sign $v", withPopups.contains(v))
    }
    @Test fun englishUnaffected() {
        val r = Layouts.build(Layer.LETTERS, false, true, "Go", "English", "EN", false)
        assertTrue(r.last().none { it.code == Codes.LANG })
    }
}

class MyanmarTextTest {
    @Test fun tallAa() {
        for (w in listOf("င", "ပ", "ခ", "ဂ", "ဒ", "ဝ", "ခေ", "ပေ", "ဒေ")) assertTrue(w, MyanmarText.wantsTallAa(w))
        for (w in listOf("က", "မ", "ကေ", "ပြ", "ခွ", "ဂျ", "သ္ပ", "")) assertTrue(w, !MyanmarText.wantsTallAa(w))
    }
}
