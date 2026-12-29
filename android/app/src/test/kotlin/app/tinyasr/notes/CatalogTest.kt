package app.tinyasr.notes

import app.tinyasr.notes.language.Catalog
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {
    private val catalog = Catalog.parse(File("../../speech/assets/catalog.json").readText())

    @Test
    fun `has every language once with the most dedicated model`() {
        assertTrue(catalog.languages.size >= 75)
        assertEquals(catalog.languages.size, catalog.languages.distinctBy { it.code }.size)
        assertEquals("bn", catalog.language("bn")!!.model.id)
    }

    @Test
    fun `finds the language of the phone`() {
        assertEquals("en", catalog.matching(Locale.forLanguageTag("en-GB"))?.code)
        assertEquals("de", catalog.matching(Locale.GERMANY)?.code)
        assertEquals("uz-Latn", catalog.matching(Locale.forLanguageTag("uz"))?.code)
        assertNull(catalog.matching(Locale.forLanguageTag("tlh")))
    }

    @Test
    fun `can be searched by either name`() {
        val persian = catalog.language("fa")!!
        assertTrue(persian.matches("pers") && persian.matches("فارسی") && persian.matches(" ") && !persian.matches("german"))
    }
}
