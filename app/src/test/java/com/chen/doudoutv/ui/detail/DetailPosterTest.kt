package com.chen.doudoutv.ui.detail

import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.tmdb.TmdbClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailPosterTest {

    private val item = MediaEntity(
        sourceId = 1L,
        uri = "",
        title = "沙丘2",
        posterUrl = "https://media/poster.jpg",
        backdropUrl = "https://media/backdrop.jpg"
    )

    @Test
    fun `uses tmdb multiple posters first and dedupes`() {
        val tmdb = TmdbClient.ScrapeResult(
            posterUrl = "https://tmdb/p1-w500.jpg",
            posterUrls = listOf(
                "https://tmdb/p1.jpg",
                " ",
                "https://tmdb/p2.jpg",
                "https://tmdb/p1.jpg"
            )
        )
        assertEquals(
            listOf("https://tmdb/p1.jpg", "https://tmdb/p2.jpg"),
            buildFullscreenPosters(tmdb, item)
        )
    }

    @Test
    fun `falls back to tmdb primary poster when multiple list is empty`() {
        val tmdb = TmdbClient.ScrapeResult(
            posterUrl = "https://tmdb/primary.jpg",
            posterUrls = emptyList()
        )
        assertEquals(
            listOf("https://tmdb/primary.jpg"),
            buildFullscreenPosters(tmdb, item)
        )
    }

    @Test
    fun `falls back to media poster when tmdb has no poster`() {
        assertEquals(listOf("https://media/poster.jpg"), buildFullscreenPosters(null, item))
        assertEquals(
            listOf("https://media/poster.jpg"),
            buildFullscreenPosters(TmdbClient.ScrapeResult(), item)
        )
    }

    @Test
    fun `falls back to backdrop and finally empty`() {
        val backdropOnly = item.copy(posterUrl = "", backdropUrl = "https://media/backdrop.jpg")
        assertEquals(listOf("https://media/backdrop.jpg"), buildFullscreenPosters(null, backdropOnly))

        val noArt = item.copy(posterUrl = "", backdropUrl = "")
        assertTrue(buildFullscreenPosters(null, noArt).isEmpty())
        assertTrue(buildFullscreenPosters(null, null).isEmpty())
    }

    @Test
    fun `scroll progress maps first item offset over header height`() {
        assertEquals(0f, posterScrollProgress(0, 0, 500), 0.0001f)
        assertEquals(0.5f, posterScrollProgress(0, 250, 500), 0.0001f)
        assertEquals(1f, posterScrollProgress(0, 800, 500), 0.0001f)
        assertEquals(1f, posterScrollProgress(1, 0, 500), 0.0001f)
        assertEquals(0f, posterScrollProgress(0, -30, 500), 0.0001f)
        assertEquals(0f, posterScrollProgress(0, 100, 0), 0.0001f)
    }

    @Test
    fun `detail poster shrinks and fades out while scrolling up`() {
        assertEquals(1f, posterDetailScale(0f), 0.0001f)
        assertTrue(posterDetailScale(0.5f) < 1f)
        assertTrue(posterDetailScale(0.5f) > posterDetailScale(1f))
        assertEquals(0.62f, posterDetailScale(1f), 0.0001f)
        assertEquals(1f, posterDetailScale(-1f), 0.0001f)
        assertEquals(0.62f, posterDetailScale(2f), 0.0001f)

        assertEquals(1f, posterDetailAlpha(0f), 0.0001f)
        assertEquals(0.5f, posterDetailAlpha(0.5f), 0.0001f)
        assertEquals(0f, posterDetailAlpha(1f), 0.0001f)
        assertEquals(1f, posterDetailAlpha(-1f), 0.0001f)
        assertEquals(0f, posterDetailAlpha(2f), 0.0001f)
    }
}
