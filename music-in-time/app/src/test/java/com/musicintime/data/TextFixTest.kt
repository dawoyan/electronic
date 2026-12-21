package com.musicintime.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TextFixTest {
    private fun latin1(s: String, cs: String) = String(s.toByteArray(charset(cs)), Charsets.ISO_8859_1)

    @Test
    fun utf8ReadAsLatin1_isRepaired() {
        assertEquals("Музыка на радио", TextFix.tag(latin1("Музыка на радио", "UTF-8")))
        assertEquals("Արամ Ասատրյան", TextFix.tag(latin1("Արամ Ասատրյան", "UTF-8")))
    }

    @Test
    fun cp1251ReadAsLatin1_isRepaired() {
        assertEquals("Сплин", TextFix.tag(latin1("Сплин", "windows-1251")))
    }

    @Test
    fun normalTextUnchanged() {
        for (s in listOf("The Black Eyed Peas", "Beyoncé", "Céline Dion", "Mötley Crüe", "Ля-Ля", "Музыка", "", "Sigur Rós – Hoppípolla")) {
            assertEquals(s, TextFix.tag(s))
        }
        assertEquals(null, TextFix.tag(null))
    }
}
