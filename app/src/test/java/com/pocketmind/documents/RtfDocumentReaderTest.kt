package com.pocketmind.documents

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RtfDocumentReaderTest {
    @Test fun readsParagraphsTabsAndEscapedCharacters() {
        val rtf = """{\rtf1\ansi Hello \b bold\b0\par Name\tab Value\par Escaped \{brace\} \~space}"""
        val text = RtfDocumentReader.read(ByteArrayInputStream(rtf.toByteArray(Charsets.ISO_8859_1)))
        assertTrue(text.contains("Hello bold"))
        assertTrue(text.contains("Name\tValue"))
        assertTrue(text.contains("{brace}"))
    }

    @Test fun skipsMetadataAndPictureDestinations() {
        val rtf = """{\rtf1{\info secret metadata}{\pict fakeimage}Visible text\par}"""
        val text = RtfDocumentReader.read(ByteArrayInputStream(rtf.toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Visible text", text)
    }

    @Test fun decodesWindows1252HexEscapesAndSkipsIgnorableDestinations() {
        val rtf = """{\\rtf1\\ansi Caf\\'e9 {\\*\\generator hidden metadata} visible}"""
        val text = RtfDocumentReader.read(ByteArrayInputStream(rtf.toByteArray(Charsets.ISO_8859_1)))
        assertTrue(text.contains("Café"))
        assertTrue(text.contains("visible"))
        org.junit.Assert.assertFalse(text.contains("hidden metadata"))
    }

    @Test fun decodesUnicodeAndFallbackCharacters() {
        val rtf = """{\rtf1\ansi\uc1 Caf\u233? and \u8217?quote}"""
        val text = RtfDocumentReader.read(ByteArrayInputStream(rtf.toByteArray(Charsets.ISO_8859_1)))
        assertTrue(text.contains("Café"))
        assertTrue(text.contains("’quote"))
    }
}
