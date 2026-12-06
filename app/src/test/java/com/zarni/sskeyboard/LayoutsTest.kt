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

class VoiceClipTest {
    private fun pcm(vararg v: Int) = ByteArray(v.size * 2).also { b -> v.forEachIndexed { i, x -> b[i * 2] = x.toByte(); b[i * 2 + 1] = (x shr 8).toByte() } }
    @Test fun silenceIsDropped() { assertNull(VoiceClip.level(pcm(0, 120, -349, 200))) }
    @Test fun quietClipIsTurnedUp() {
        val l = VoiceClip.level(pcm(1000, -500))!!
        assertEquals(1000, l.peak)
        val first = (l.pcm[1].toInt() shl 8) or (l.pcm[0].toInt() and 0xFF)
        assertEquals(Math.round(1000 * 0.7 * 32767 / 1000).toInt(), first)
    }
    @Test fun loudClipIsLeftAlone() { val p = pcm(30000, -100); assertSame(p, VoiceClip.level(p)!!.pcm) }
    @Test fun loops() {
        assertTrue(VoiceClip.looksLikeLoop("ok ok ok"))
        assertTrue(VoiceClip.looksLikeLoop("ပါပါပါပါပါ"))
        assertFalse(VoiceClip.looksLikeLoop("ဒါဆို ငါရိုက်တာက နင်နေမှကောင်းရဲ့လားကွာ။"))
        assertFalse(VoiceClip.looksLikeLoop("hello hello there"))
    }
    @Test fun wavHeader() { val w = VoiceClip.wav(pcm(1, 2)); assertEquals(48, w.size); assertEquals("RIFF", String(w, 0, 4)); assertEquals("WAVE", String(w, 8, 4)) }
}

class ForeignScriptTest {
    @Test fun scripts() {
        assertFalse(VoiceClip.foreignScript("ပြီးတော့ app ရဲ့ design ကို ပြင်ပေးပါဦး။ OK, 123!"))
        assertTrue(VoiceClip.foreignScript("अभी मैं"))
        assertTrue(VoiceClip.foreignScript("နော်န๊ော်"))
    }
}

class AdtsTest {
    @Test fun header() {
        // Same header ffmpeg writes for a 16 kHz mono AAC-LC frame of 200 bytes.
        val h = AacEncoder.adtsHeader(200, 16000).map { it.toInt() and 0xFF }
        assertEquals(listOf(0xFF, 0xF1, 0x60, 0x40, 0x19, 0xFF, 0xFC), h)
    }
}

class FlacTest {
    @Test fun encodesWithHeaderAndShrinks() {
        val n = 16000 * 3 + 123
        val pcm = ByteArray(n * 2)
        val rnd = java.util.Random(1)
        for (i in 0 until n) {
            val v = (8000 * Math.sin(i * 0.05) + 3000 * Math.sin(i * 0.31) + rnd.nextGaussian() * 200).toInt().coerceIn(-32768, 32767)
            pcm[i * 2] = v.toByte(); pcm[i * 2 + 1] = (v shr 8).toByte()
        }
        val f = FlacEncoder.encode(pcm)
        assertEquals("fLaC", String(f, 0, 4))
        assertTrue("size ${f.size}", f.size < pcm.size * 3 / 4)
        // For checking with a real decoder outside the unit test run.
        System.getenv("FLAC_OUT")?.let { java.io.File(it).apply { mkdirs() }
            java.io.File(it, "synthetic.raw").writeBytes(pcm); java.io.File(it, "synthetic.flac").writeBytes(f)
            System.getenv("FLAC_IN")?.let { inp -> java.io.File(it, "speech.flac").writeBytes(FlacEncoder.encode(java.io.File(inp).readBytes())) } }
    }
}

class WordSpacesTest {
    @Test fun burmeseSpacesRemovedEnglishKept() {
        assertEquals("ငါရိုက်တာကနေနေမှကောင်းရဲ့လားကွာ။", MyanmarText.removeWordSpaces("ငါ ရိုက်တာ က နေနေမှ ကောင်း ရဲ့ လား ကွာ ။"))
        assertEquals("ပြီးတော့ app ရဲ့ design ကိုပြင်ပေးပါဦး။", MyanmarText.removeWordSpaces("ပြီး တော့ app ရဲ့ design ကို ပြင်ပေးပါဦး။"))
        assertEquals("hello world", MyanmarText.removeWordSpaces("hello world"))
        assertEquals("၁၂ခု", MyanmarText.removeWordSpaces("၁၂ ခု"))
    }
}

class HintsTest {
    @Test fun burmeseDigitsWithoutNumberRow() {
        val r = Layouts.build(Layer.LETTERS, false, false, "Go", "m", "MY", true)
        assertEquals("၁", r[0][0].hint); assertEquals("၀", r[0][9].hint)
        assertNull(Layouts.build(Layer.LETTERS, false, true, "Go", "m", "MY", true)[1][0].hint)
    }
    @Test fun accentKeysKeepTheirNumber() {
        val e = Layouts.build(Layer.LETTERS, false, false, "Go", "English")[0].first { it.label == "e" }
        assertEquals("3", e.hint); assertTrue(e.popups.isNotEmpty())   // long-press shows hint first, then accents
    }
}
