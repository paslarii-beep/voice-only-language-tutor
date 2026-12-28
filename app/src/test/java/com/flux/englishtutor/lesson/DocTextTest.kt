/*
 * Unit tests for the text extraction and splitting of imported files.
 */
package com.flux.englishtutor.lesson

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocTextTest {

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun kindOf_recognisesFilesByTheirFirstBytes() {
        assertEquals(DocText.Kind.Pdf, DocText.kindOf("x.bin", "%PDF-1.7".toByteArray()))
        assertEquals(DocText.Kind.Zip, DocText.kindOf("x.docx", zip("a" to "b")))
        assertEquals(DocText.Kind.Rtf, DocText.kindOf("x", "{\\rtf1 hi}".toByteArray()))
        assertEquals(DocText.Kind.OldWord, DocText.kindOf("x.doc", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())))
        assertEquals(DocText.Kind.Markup, DocText.kindOf("book.fb2", "<FictionBook>".toByteArray()))
        assertEquals(DocText.Kind.Plain, DocText.kindOf("notes.txt", "hello".toByteArray()))
    }

    @Test
    fun extract_docx_keepsParagraphsAndUnescapes() {
        val xml = "<w:document><w:body><w:p><w:r><w:t>Overactive bladder &amp; urgency</w:t></w:r></w:p>" +
            "<w:p><w:r><w:t>Second</w:t></w:r><w:r><w:t> paragraph</w:t></w:r></w:p></w:body></w:document>"
        val text = DocText.tidy(DocText.extract("paper.docx", zip("word/document.xml" to xml, "word/styles.xml" to "<x/>")))
        assertEquals("Overactive bladder & urgency\nSecond paragraph", text)
    }

    @Test
    fun extract_epub_readsChaptersInOrderAndDropsStyles() {
        val one = "<html><head><style>p{color:red}</style><title>T</title></head><body><h1>Chapter 1</h1><p>First&nbsp;line.</p></body></html>"
        val two = "<html><body><p>Second &#8212; line.</p><script>alert(1)</script></body></html>"
        val text = DocText.tidy(DocText.extract("book.epub", zip("mimetype" to "application/epub+zip", "OEBPS/c1.xhtml" to one, "OEBPS/c2.xhtml" to two)))
        // Headings and paragraphs are separate blocks, so an empty line may stand between them.
        assertEquals(listOf("Chapter 1", "First line.", "Second — line."), text.lines().filter { it.isNotBlank() })
        assertFalse("color" in text)
        assertFalse("alert" in text)
    }

    @Test
    fun extract_plainText_readsUtf8AndWindows1251() {
        assertEquals("Привет, world", DocText.extract("a.txt", "Привет, world".toByteArray(Charsets.UTF_8)))
        assertEquals("Привет", DocText.extract("a.txt", "Привет".toByteArray(charset("windows-1251"))))
    }

    @Test
    fun extract_rtf_dropsControlWordsAndFontTable() {
        val rtf = "{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}\\f0 Hello\\par World \\u1055?\\'f0}"
        assertEquals("Hello\nWorld Пр", DocText.tidy(DocText.extract("a.rtf", rtf.toByteArray(Charsets.ISO_8859_1))))
    }

    @Test
    fun extract_docx_leavesOutFieldCodesDeletedTextAndPictureOffsets() {
        val xml = "<w:p><w:r><w:t xml:space=\"preserve\">Urgency </w:t></w:r>" +
            "<w:r><w:instrText>ADDIN ZOTERO_ITEM {\"citationID\":\"x\"}</w:instrText></w:r>" +
            "<w:del><w:r><w:delText>removed</w:delText></w:r></w:del>" +
            "<w:r><w:drawing><wp:posOffset>12345</wp:posOffset></w:drawing></w:r>" +
            "<mc:AlternateContent><mc:Choice><w:r><w:t>box</w:t></w:r></mc:Choice><mc:Fallback><w:r><w:t>box</w:t></w:r></mc:Fallback></mc:AlternateContent>" +
            "<w:r><w:tab/><w:t>is</w:t><w:tab/><w:t>common</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>cell</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
        val text = DocText.tidy(DocText.extract("paper.docx", zip("word/document.xml" to xml)))
        assertEquals("Urgency box is common\ncell", text)
    }

    @Test
    fun extract_pptx_readsSlidesInNumberOrder() {
        fun slide(text: String) = "<p:sld><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:sld>"
        val text = DocText.tidy(
            DocText.extract("talk.pptx", zip("ppt/slides/slide10.xml" to slide("ten"), "ppt/slides/slide2.xml" to slide("two"), "ppt/slides/slide1.xml" to slide("one"))),
        )
        assertEquals(listOf("one", "two", "ten"), text.lines().filter { it.isNotBlank() })
    }

    @Test
    fun extract_rtf_keepsQuotesDashesAndDoesNotDoubleUnicode() {
        val rtf = "{\\rtf1 don\\rquote t \\ldblquote wait\\rdblquote  \\emdash  \\u1076\\'e4\\u1072?}"
        assertEquals("don’t “wait” — да", DocText.tidy(DocText.extract("a.rtf", rtf.toByteArray(Charsets.ISO_8859_1))))
    }

    @Test(expected = IOException::class)
    fun extract_zipWithoutText_isRefusedWithAMessage() {
        DocText.extract("photos.zip", zip("a.jpg" to "x"))
    }

    @Test(expected = IOException::class)
    fun extract_binaryRubbish_isRefused() {
        DocText.extract("a.dat", ByteArray(400) { (it % 7).toByte() })
    }

    @Test
    fun split_cutsAtParagraphBordersAndLosesNothing() {
        val paragraphs = (1..40).map { "Paragraph $it. " + "word ".repeat(60).trim() }
        val text = paragraphs.joinToString("\n")
        val parts = DocText.split(text, 2_000)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 2_000 })
        assertEquals(text, parts.joinToString("\n"))
        // No paragraph is cut in the middle.
        assertTrue(parts.all { part -> part.lines().all { it in paragraphs } })
    }

    @Test
    fun split_cutsOneEndlessParagraphAtSentences() {
        val text = "This is a sentence. ".repeat(500).trim()
        val parts = DocText.split(text, 1_000)
        assertTrue(parts.all { it.length <= 1_000 })
        assertTrue(parts.dropLast(1).all { it.endsWith(".") })
        assertEquals(text.replace(" ", ""), parts.joinToString("").replace(" ", ""))
    }

    @Test
    fun split_shortTextStaysWhole() {
        assertEquals(listOf("short"), DocText.split("short", 100))
    }
}
