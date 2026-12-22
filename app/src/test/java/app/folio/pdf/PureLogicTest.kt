package app.folio.pdf

import app.folio.pdf.pdf.PageGeometry
import app.folio.pdf.pdf.PageRanges
import app.folio.pdf.pdf.Pt
import app.folio.pdf.pdf.TextSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PureLogicTest {
    @Test fun searchIgnoresCaseAndAccents() {
        val text = "Isto não é Não"
        assertEquals(listOf("não", "Não"), TextSearch.find(text, "nao").map { text.substring(it) })
        assertEquals(1, TextSearch.find("informacao", "INFORMAÇÃO").size)
    }

    @Test fun searchCrossesLineBreaksAndLigatures() {
        assertEquals(1, TextSearch.find("total\r\n amount", "total amount").size)
        val text = "the ﬁnal page"
        assertEquals("ﬁnal", text.substring(TextSearch.find(text, "final").single()))
    }

    @Test fun blankSearchFindsNothing() = assertTrue(TextSearch.find("a b", "  ").isEmpty())

    @Test fun wordAtTakesTheWholeWord() {
        val t = "olá, coração!"
        assertEquals("coração", t.substring(TextSearch.wordAt(t, 7)!!))
        assertNull(TextSearch.wordAt(t, 4))
        assertNull(TextSearch.wordAt(t, 99))
    }

    @Test fun rangesReadLikePeopleTypeThem() {
        assertEquals(listOf(listOf(0, 1, 2), listOf(4)), PageRanges.parse("1-3, 5", 10))
        assertEquals(listOf(listOf(7, 8, 9)), PageRanges.parse("8-", 10))
        assertEquals(listOf(listOf(0, 1)), PageRanges.parse("-2", 10))
        for (bad in listOf("", "0", "11", "5-3", "a", "1-99", "-", "99999999999"))
            assertNull(bad, PageRanges.parse(bad, 10))
        assertEquals(listOf(listOf(0, 1), listOf(2)), PageRanges.everyN(2, 3))
    }

    @Test fun geometryRoundTripsForEveryRotation() {
        for (r in listOf(0, 90, 180, 270, -90)) {
            val g = PageGeometry.of(10f, 20f, 210f, 320f, r)
            val p = g.toPdf(30f, 40f)
            assertEquals(Pt(30f, 40f), g.toDisplay(p.x, p.y))
            assertEquals(if (r % 180 == 0) 200f else 300f, g.width)
        }
        // Turned 90 degrees clockwise, the page's bottom-left corner is what you see top-left.
        assertEquals(Pt(10f, 20f), PageGeometry.of(10f, 20f, 210f, 320f, 90).toPdf(0f, 0f))
    }

    @Test fun geometryFromCornersMatches() {
        val a = PageGeometry.of(0f, 0f, 100f, 200f, 270)
        val b = PageGeometry.fromCorners(a.toPdf(0f, 0f), a.toPdf(a.width, 0f), a.toPdf(0f, a.height))
        assertEquals(a.toPdf(12f, 34f), b.toPdf(12f, 34f))
    }
}
