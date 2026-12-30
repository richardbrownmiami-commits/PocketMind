package com.pocketmind.documents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficeHtmlRendererTest {
    @Test fun escapesMarkup() {
        val html = OfficeHtmlRenderer.render("Quarterly <script>alert(1)</script> & notes", "docx")
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("&amp; notes"))
        assertFalse(html.contains("<script>alert"))
    }

    @Test fun rendersSpreadsheetRowsAsTable() {
        val html = OfficeHtmlRenderer.render("Sheet sheet1.xml\nName\tAmount\nBooks\t42", "xlsx")
        assertTrue(html.contains("<table>"))
        assertTrue(html.contains("<td>Name</td>"))
        assertTrue(html.contains("<td>42</td>"))
    }

    @Test fun rendersPresentationSlidesSeparately() {
        val html = OfficeHtmlRenderer.render("Slide 1\nWelcome\n\nSlide 2\nNext steps", "pptx")
        assertTrue(html.contains("<section class=\"slide\">"))
        assertTrue(html.contains("<h1>Slide 1</h1>"))
        assertTrue(html.contains("<h1>Slide 2</h1>"))
    }
}
