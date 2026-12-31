package com.chen.doudoutv.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrapedMetaUrlTest {

    @Test
    fun `encodeUrls trims filters blanks commas and duplicates`() {
        val encoded = ScrapedMetaEntity.encodeUrls(
            listOf(
                " https://a/p1.jpg ",
                "",
                "   ",
                "https://a/has,comma.jpg",
                "https://a/p1.jpg",
                "https://a/p2.jpg"
            )
        )
        assertEquals("https://a/p1.jpg,https://a/p2.jpg", encoded)
    }

    @Test
    fun `decodeUrls trims filters blanks and keeps order`() {
        val decoded = ScrapedMetaEntity.decodeUrls(" https://a/p1.jpg , ,https://a/p2.jpg,https://a/p1.jpg ")
        assertEquals(listOf("https://a/p1.jpg", "https://a/p2.jpg"), decoded)
    }

    @Test
    fun `decodeUrls of blank string is empty`() {
        assertTrue(ScrapedMetaEntity.decodeUrls("").isEmpty())
        assertTrue(ScrapedMetaEntity.decodeUrls(" , , ").isEmpty())
    }

    @Test
    fun `toScrapeResult returns stored multiple posters`() {
        val entity = entity(posterUrl = "https://a/p1.jpg", posterUrls = "https://a/p1.jpg,https://a/p2.jpg")
        val result = entity.toScrapeResult()
        assertEquals("https://a/p1.jpg", result.posterUrl)
        assertEquals(listOf("https://a/p1.jpg", "https://a/p2.jpg"), result.posterUrls)
    }

    @Test
    fun `toScrapeResult falls back to single posterUrl for old rows`() {
        val entity = entity(posterUrl = "https://a/old.jpg", posterUrls = "")
        val result = entity.toScrapeResult()
        assertEquals(listOf("https://a/old.jpg"), result.posterUrls)
    }

    @Test
    fun `toScrapeResult has empty list when no poster at all`() {
        val entity = entity(posterUrl = "", posterUrls = "")
        assertTrue(entity.toScrapeResult().posterUrls.isEmpty())
    }

    @Test
    fun `toScrapeResult returns stored multiple backdrops`() {
        val entity = entity(
            posterUrl = "",
            posterUrls = "",
            backdropUrl = "https://a/b1.jpg",
            backdropUrls = "https://a/b1.jpg,https://a/b2.jpg"
        )
        assertEquals(
            listOf("https://a/b1.jpg", "https://a/b2.jpg"),
            entity.toScrapeResult().backdropUrls
        )
    }

    @Test
    fun `toScrapeResult falls back to single backdropUrl for old rows`() {
        val entity = entity(posterUrl = "", posterUrls = "", backdropUrl = "https://a/old-b.jpg")
        assertEquals(listOf("https://a/old-b.jpg"), entity.toScrapeResult().backdropUrls)
    }

    private fun entity(
        posterUrl: String,
        posterUrls: String,
        backdropUrl: String = "",
        backdropUrls: String = ""
    ) = ScrapedMetaEntity(
        scrapeKey = "k",
        titleKey = "t",
        queryTitle = "q",
        kind = "MOVIE",
        year = 2024,
        overview = "",
        genres = "",
        rating = 8.0,
        posterUrl = posterUrl,
        posterUrls = posterUrls,
        backdropUrl = backdropUrl,
        backdropUrls = backdropUrls,
        logoUrl = "",
        tagline = "",
        directorsJson = "",
        castJson = "",
        scrapedAt = 1L
    )
}
