package com.openband.app.ui

import com.openband.app.model.DataExport
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardTest {
    private val page = File("src/main/assets/${DataExport.DASHBOARD_PAGE}").readText()

    @Test fun `the data goes in once, inside a block that is not run`() {
        assertEquals(2, page.split(DataExport.DASHBOARD_DATA).size)
        assertTrue("<script type=\"application/json\" id=\"data\">${DataExport.DASHBOARD_DATA}</script>" in page)
    }

    @Test fun `it reaches for nothing outside`() {
        assertTrue("default-src 'none'" in page)
        // The one address is the name of SVG, which is never opened.
        assertEquals(listOf("http://www.w3.org/2000/svg"), Regex("https?://[^\"' )]+").findAll(page).map { it.value }.toList())
        assertFalse(Regex("innerHTML|outerHTML|insertAdjacentHTML|document\\.write|eval\\(").containsMatchIn(page))
    }
}
