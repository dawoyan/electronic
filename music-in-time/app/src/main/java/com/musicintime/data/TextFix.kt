package com.musicintime.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Repairs song tags Android's media scanner decoded with the wrong charset —
 * e.g. Cyrillic "Музыка" shown as "ÐœÑƒÐ·Ñ‹ÐºÐ°" (UTF-8 read as Latin-1) or as
 * "Ìóçûêà" (Windows-1251 read as Latin-1). Normal text, including Western accented
 * names like "Beyoncé", is returned unchanged.
 */
object TextFix {
    private val LATIN1 = Charsets.ISO_8859_1
    private val CP1251: Charset? = runCatching { Charset.forName("windows-1251") }.getOrNull()

    fun tag(s: String?): String? {
        if (s.isNullOrEmpty()) return s
        // Only text made of single-byte chars with some high ones can be a mis-decoding.
        if (s.any { it.code > 0xFF } || s.none { it.code >= 0x80 }) return s
        val bytes = s.toByteArray(LATIN1)
        strictDecode(bytes, Charsets.UTF_8)?.let { if (it != s && it.any { c -> c.code > 0xFF }) return it }
        // Windows-1251: only when most letters are high bytes (a whole Cyrillic word),
        // never for a Latin name with an accent or two.
        val letters = s.count { it.isLetter() }
        val high = s.count { it.code in 0xC0..0xFF }
        if (CP1251 != null && letters > 0 && high * 10 >= letters * 6 && s.none { it.code in 0x80..0x9F }) {
            strictDecode(bytes, CP1251)?.let { return it }
        }
        return s
    }

    private fun strictDecode(bytes: ByteArray, cs: Charset): String? = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
