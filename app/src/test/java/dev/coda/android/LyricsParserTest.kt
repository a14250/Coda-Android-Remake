package dev.coda.android

import dev.coda.android.lyrics.LyricsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun `expands multi timestamp lines and drops credits`() {
        val lrc = """
            [ti:如也]
            [ar:陈粒]
            [offset:0]
            作词：陈粒
            作曲：陈粒
            [00:01.00]第一句
            [00:05.20][00:30.10]副歌重复
        """.trimIndent()

        val lines = LyricsParser.parse(lrc)

        assertEquals(3, lines.size)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals("第一句", lines[0].text)
        assertEquals(5_200L, lines[1].startMs)
        assertEquals(30_100L, lines[2].startMs)
        assertTrue(lines.none { it.text.contains("陈粒") })
    }

    @Test
    fun `applies negative offset`() {
        val lrc = """
            [offset:-500]
            [00:10.00]迟半秒
        """.trimIndent()

        val lines = LyricsParser.parse(lrc)
        assertEquals(9_500L, lines.single().startMs)
    }

    @Test
    fun `active index follows position`() {
        val lines = listOf(
            LyricsParser.Line(0, "a"),
            LyricsParser.Line(3_000, "b"),
            LyricsParser.Line(6_000, "c"),
        )

        assertEquals(-1, LyricsParser.activeIndex(lines, -1))
        assertEquals(0, LyricsParser.activeIndex(lines, 0))
        assertEquals(0, LyricsParser.activeIndex(lines, 2_999))
        assertEquals(1, LyricsParser.activeIndex(lines, 3_000))
        assertEquals(2, LyricsParser.activeIndex(lines, 99_000))
        assertEquals(-1, LyricsParser.activeIndex(emptyList(), 1_000))
    }

    @Test
    fun `credit detection covers chinese and english labels`() {
        assertTrue(LyricsParser.isCredit("作词：张三"))
        assertTrue(LyricsParser.isCredit("Producer: Bob"))
        assertTrue(LyricsParser.isCredit("Lyrics by Carol"))
        assertTrue(!LyricsParser.isCredit("我在等你回头"))
    }
}
