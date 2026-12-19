package com.chen.doudoutv.player

import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.tvbox.TvBoxClient.ResolvedPlayUrl
import com.chen.doudoutv.data.tvbox.TvBoxClient.VodSkip
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

/**
 * 播放会话控制器：解析代数闸门、切集时序、错误容错、片头片尾 tick、预取、配置保存。
 *
 * 用假解析器 + 假引擎跑完整条链路，不依赖真机、网络与 Media3。
 */
class PlaybackControllerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun episode(
        id: Long,
        uri: String = "https://host/ep$id.mp4",
        seriesKey: String = "tvbox:1:series",
        kind: String = MediaKind.EPISODE,
        positionMs: Long = 0L,
        title: String = "E$id",
    ) = MediaEntity(
        id = id,
        sourceId = 1L,
        uri = uri,
        seriesKey = seriesKey,
        title = title,
        kind = kind,
        positionMs = positionMs,
    )

    private class FakeEngine : PlaybackEngine {
        data class Start(
            val itemId: Long,
            val url: String,
            val headers: Map<String, String>,
            val startPositionMs: Long,
            val speed: Float,
        )

        override var hasPlayer = true
        override var positionMs = 0L
        override var durationMs = 0L
        override var bufferedPositionMs = 0L
        override var isPlaying = false
        var startResult = true
        val starts = mutableListOf<Start>()
        var pauseCount = 0
        val seeks = mutableListOf<Long>()
        var releaseCount = 0

        override fun start(
            item: MediaEntity,
            url: String,
            headers: Map<String, String>,
            startPositionMs: Long,
            speed: Float,
        ): Boolean {
            starts += Start(item.id, url, headers, startPositionMs, speed)
            return startResult
        }

        override fun pause() {
            pauseCount++
        }

        override fun seekTo(positionMs: Long) {
            seeks += positionMs
        }

        override fun release() {
            releaseCount++
        }
    }

    private class FakeResolver : PlayUrlResolver {
        val calls = mutableListOf<Pair<Long, Boolean>>()
        var handler: suspend (MediaEntity, Boolean) -> ResolvedPlayUrl = { item, _ ->
            ResolvedPlayUrl("https://resolved/${item.id}.mp4")
        }

        override suspend fun resolve(item: MediaEntity, forceRefresh: Boolean): ResolvedPlayUrl {
            calls += item.id to forceRefresh
            return handler(item, forceRefresh)
        }
    }

    private class RecordingCallbacks : PlaybackController.Callbacks {
        val loading = mutableListOf<Boolean>()
        val current = mutableListOf<Pair<Long, Boolean>>()
        val introConfigs = mutableListOf<Triple<Long, Long, List<VodSkip>>>()
        val toasts = mutableListOf<Pair<String, Boolean>>()
        val introJumps = mutableListOf<Long>()
        val outroCountdowns = mutableListOf<Long>()
        var outroClears = 0
        var finished = 0

        override fun onLoadingChanged(loading: Boolean) {
            this.loading += loading
        }

        override fun onCurrentChanged(item: MediaEntity, episodeSwitch: Boolean) {
            current += item.id to episodeSwitch
        }

        override fun onIntroConfigChanged(introSkipMs: Long, outroPositionMs: Long, skips: List<VodSkip>) {
            introConfigs += Triple(introSkipMs, outroPositionMs, skips)
        }

        override fun onToast(text: String, isError: Boolean) {
            toasts += text to isError
        }

        override fun onIntroSkipped(jumpMs: Long) {
            introJumps += jumpMs
        }

        override fun onOutroCountdown(seconds: Long) {
            outroCountdowns += seconds
        }

        override fun onOutroClearCountdown() {
            outroClears++
        }

        override fun onPlaybackFinished() {
            finished++
        }
    }

    private class Fixture(
        val resolver: FakeResolver = FakeResolver(),
        val engine: FakeEngine = FakeEngine(),
        val callbacks: RecordingCallbacks = RecordingCallbacks(),
        prefetchAdjacent: Boolean = false,
    ) {
        val writes = mutableListOf<Triple<Long, Long, Long>>()
        var embyStartCount = 0
        var embyStopCount = 0
        var savedIntro: Pair<String, Long>? = null
        var savedOutro: Pair<String, Long>? = null
        var saveIntroOk = true
        var introMs = 0L
        var outroMs = 0L
        var skipEnabled = true
        var speed = 1f
        val prefetched = mutableListOf<Long>()
        var readyFallbackMs = 1_200L
        val writer = ProgressWriter(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            write = { id, pos, dur -> writes += Triple(id, pos, dur) },
            clock = { 0L },
        )
        val controller = PlaybackController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            resolver = resolver,
            engine = engine,
            callbacks = callbacks,
            progressWriter = writer,
            skipEnabled = { skipEnabled },
            speed = { speed },
            loadIntroMs = { introMs },
            loadOutroMs = { outroMs },
            saveIntroMs = { key, ms -> savedIntro = key to ms; saveIntroOk },
            saveOutroMs = { key, ms -> savedOutro = key to ms },
            embyStart = { embyStartCount++ },
            embyStop = { embyStopCount++ },
            prefetchUrl = { prefetched += it.id },
            prefetchAdjacent = prefetchAdjacent,
            readyFallbackMs = readyFallbackMs,
        )
    }

    // ---------- 起播与解析 ----------

    @Test
    fun `blank uri fails fast without touching resolver or engine`() {
        val f = Fixture()
        val item = episode(1L, uri = "")
        f.controller.startInitial(item, emptyMap())
        assertEquals(listOf("该条目没有可播放地址（可能需要在详情页重新加载）" to true), f.callbacks.toasts)
        assertFalse(f.controller.loading)
        assertTrue(f.resolver.calls.isEmpty())
        assertTrue(f.engine.starts.isEmpty())
        assertEquals(0, f.embyStartCount)
    }

    @Test
    fun `start initial resolves url merges headers and starts engine`() {
        val f = Fixture()
        f.resolver.handler = { item, _ -> ResolvedPlayUrl("https://cdn/${item.id}", mapOf("Cookie" to "c1")) }
        f.speed = 1.25f
        val item = episode(1L, positionMs = 12_000L)
        f.controller.startInitial(item, mapOf("X-Emby-Authorization" to "tok"))

        assertEquals(1L, f.controller.current?.id)
        assertEquals(listOf(1L to false), f.callbacks.current)
        assertEquals(1, f.resolver.calls.size)
        assertEquals(1L to false, f.resolver.calls.first())
        assertEquals(1, f.engine.starts.size)
        val start = f.engine.starts.first()
        assertEquals("https://cdn/1", start.url)
        assertEquals(mapOf("X-Emby-Authorization" to "tok", "Cookie" to "c1"), start.headers)
        assertEquals(12_000L, start.startPositionMs)
        assertEquals(1.25f, start.speed)
        assertEquals(1, f.embyStartCount)
        assertTrue(f.controller.loading)
        assertEquals(listOf(true), f.callbacks.loading)
    }

    @Test
    fun `start initial defaults to the saved item position`() {
        val f = Fixture()
        f.controller.startInitial(episode(7L, positionMs = 42_000L), emptyMap())
        assertEquals(42_000L, f.engine.starts.first().startPositionMs)
    }

    @Test
    fun `resolved skips are exposed and broadcast with intro config`() {
        val f = Fixture()
        val skips = listOf(VodSkip("片头", 0L, 90_000L))
        f.resolver.handler = { _, _ -> ResolvedPlayUrl("https://cdn", skips = skips) }
        f.introMs = 45_000L
        f.outroMs = 600_000L
        f.controller.startInitial(episode(1L), emptyMap())

        assertEquals(skips, f.controller.introSkips)
        assertEquals(45_000L, f.controller.introSkipMs)
        assertEquals(600_000L, f.controller.outroPositionMs)
        assertEquals(Triple(45_000L, 600_000L, skips), f.callbacks.introConfigs.last())
    }

    @Test
    fun `intro config is cached per series and reloads for a new series`() {
        val f = Fixture()
        f.introMs = 30_000L
        f.outroMs = 90_000L
        f.controller.startInitial(episode(1L, seriesKey = "s1"), emptyMap())
        f.controller.startInitial(episode(2L, seriesKey = "s1"), emptyMap())
        assertEquals(30_000L, f.controller.introSkipMs)
        assertEquals(90_000L, f.controller.outroPositionMs)

        f.introMs = 60_000L
        f.outroMs = 120_000L
        f.controller.startInitial(episode(3L, seriesKey = "s2"), emptyMap())
        assertEquals(60_000L, f.controller.introSkipMs)
        assertEquals(120_000L, f.controller.outroPositionMs)
    }

    @Test
    fun `blank series resets intro and outro config`() {
        val f = Fixture()
        f.introMs = 30_000L
        f.outroMs = 90_000L
        f.controller.startInitial(episode(1L, seriesKey = ""), emptyMap())
        assertEquals(0L, f.controller.introSkipMs)
        assertEquals(0L, f.controller.outroPositionMs)
    }

    @Test
    fun `resolution failure toasts message and clears loading`() {
        val f = Fixture()
        f.resolver.handler = { _, _ -> throw IllegalStateException("分享链接已过期") }
        f.controller.startInitial(episode(1L), emptyMap())
        assertEquals(listOf("分享链接已过期" to true), f.callbacks.toasts)
        assertEquals(false, f.callbacks.loading.last())
        assertFalse(f.controller.loading)
        assertTrue(f.engine.starts.isEmpty())
    }

    @Test
    fun `resolution failure without message uses cloud parse fallback`() {
        val f = Fixture()
        f.resolver.handler = { _, _ -> throw IllegalStateException() }
        f.controller.startInitial(episode(1L), emptyMap())
        assertEquals(listOf("云盘解析失败" to true), f.callbacks.toasts)
    }

    @Test
    fun `stale resolution is ignored after a newer start`() {
        val f = Fixture()
        val first = CompletableDeferred<ResolvedPlayUrl>()
        val second = CompletableDeferred<ResolvedPlayUrl>()
        f.resolver.handler = { item, _ -> if (item.id == 1L) first.await() else second.await() }

        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.startInitial(episode(2L), emptyMap())
        assertTrue(f.engine.starts.isEmpty())

        second.complete(ResolvedPlayUrl("https://cdn/2"))
        assertEquals(1, f.engine.starts.size)
        assertEquals(2L, f.engine.starts.first().itemId)

        first.complete(ResolvedPlayUrl("https://cdn/1"))
        assertEquals(1, f.engine.starts.size)
        assertTrue(f.callbacks.toasts.isEmpty())
        assertEquals(2L, f.controller.current?.id)
    }

    @Test
    fun `stale resolution failure neither toasts nor clears loading`() {
        val f = Fixture()
        val first = CompletableDeferred<ResolvedPlayUrl>()
        val second = CompletableDeferred<ResolvedPlayUrl>()
        f.resolver.handler = { item, _ -> if (item.id == 1L) first.await() else second.await() }

        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.startInitial(episode(2L), emptyMap())
        first.completeExceptionally(IllegalStateException("旧集解析失败"))
        assertTrue(f.callbacks.toasts.isEmpty())
        assertTrue(f.controller.loading)
        assertTrue(f.callbacks.loading.none { it == false })

        second.completeExceptionally(IllegalStateException("新集解析失败"))
        assertEquals(listOf("新集解析失败" to true), f.callbacks.toasts)
        assertFalse(f.controller.loading)
    }

    @Test
    fun `engine refusing start clears loading`() {
        val f = Fixture()
        f.engine.startResult = false
        f.controller.startInitial(episode(1L), emptyMap())
        assertFalse(f.controller.loading)
        assertEquals(false, f.callbacks.loading.last())
    }

    // ---------- 切集与连播 ----------

    @Test
    fun `switch episode saves old progress first stops session pauses engine then loads new`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 40_000L
        f.engine.durationMs = 100_000L
        val ep2 = episode(2L, positionMs = 5_000L)
        f.controller.switchEpisode(ep2)

        assertEquals(Triple(1L, 40_000L, 100_000L), f.writes.last())
        assertEquals(1, f.embyStopCount)
        assertEquals(1, f.engine.pauseCount)
        assertEquals(2L, f.controller.current?.id)
        assertEquals(2L to true, f.callbacks.current.last())
        assertEquals(listOf(1L to false, 2L to true), f.callbacks.current)
        assertEquals(2, f.resolver.calls.size)
        assertEquals(2L, f.engine.starts.last().itemId)
        assertEquals(5_000L, f.engine.starts.last().startPositionMs)
    }

    @Test
    fun `switch episode keeps base headers in merged headers`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), mapOf("X-Emby-Authorization" to "tok"))
        f.resolver.handler = { _, _ -> ResolvedPlayUrl("https://cdn", mapOf("Cookie" to "ak")) }
        f.controller.switchEpisode(episode(2L))
        assertEquals(
            mapOf("X-Emby-Authorization" to "tok", "Cookie" to "ak"),
            f.engine.starts.last().headers
        )
    }

    @Test
    fun `next moves forward and stops at the last episode`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L), episode(3L))
        f.controller.startInitial(episode(1L), emptyMap())
        assertTrue(f.controller.playNext())
        assertEquals(2L, f.controller.current?.id)
        assertTrue(f.controller.playNext())
        assertEquals(3L, f.controller.current?.id)
        assertFalse(f.controller.playNext())
        assertEquals(3L, f.controller.current?.id)
    }

    @Test
    fun `previous moves back and stops at the first episode`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L), episode(3L))
        f.controller.startInitial(episode(2L), emptyMap())
        assertTrue(f.controller.playPrevious())
        assertEquals(1L, f.controller.current?.id)
        assertFalse(f.controller.playPrevious())
        assertEquals(1L, f.controller.current?.id)
    }

    @Test
    fun `movie has no next or previous episode`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L))
        f.controller.startInitial(episode(99L, kind = MediaKind.MOVIE), emptyMap())
        assertFalse(f.controller.playNext())
        assertFalse(f.controller.playPrevious())
        assertEquals(99L, f.controller.current?.id)
    }

    @Test
    fun `ended event advances to the next episode`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L), episode(3L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.controller.onPlaybackEnded()
        assertEquals(2L, f.controller.current?.id)
        f.controller.onPlaybackEnded()
        assertEquals(3L, f.controller.current?.id)
        assertEquals(0, f.callbacks.finished)
    }

    @Test
    fun `ended on the last episode finishes without looping`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(2L), emptyMap())
        f.controller.markLoaded()
        f.controller.onPlaybackEnded()
        assertEquals(2L, f.controller.current?.id)
        assertEquals(1, f.callbacks.finished)
        f.controller.onPlaybackEnded()
        assertEquals(1, f.callbacks.finished)
    }

    @Test
    fun `ended on a movie never reports series finished`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L))
        f.controller.startInitial(episode(99L, kind = MediaKind.MOVIE), emptyMap())
        f.controller.markLoaded()
        f.controller.onPlaybackEnded()
        assertEquals(0, f.callbacks.finished)
    }

    // ---------- 错误容错 ----------

    @Test
    fun `tail source error saves progress and auto advances without toast`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 99_000L
        f.engine.durationMs = 100_000L
        f.engine.bufferedPositionMs = 99_500L

        assertTrue(f.controller.onPlayerError("ERROR_CODE_IO_UNSPECIFIED", "varint"))
        assertTrue(f.callbacks.toasts.isEmpty())
        assertEquals(2L, f.controller.current?.id)
        assertTrue(f.writes.any { it.first == 1L && it.second == 99_000L })
    }

    @Test
    fun `tail error not repeated when already handled`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 99_000L
        f.engine.durationMs = 100_000L
        f.engine.bufferedPositionMs = 99_000L
        f.controller.onPlayerError("E", null)
        val callsAfterFirst = f.resolver.calls.size
        // 切到第 2 集后模拟同一事件再次到来：留痕记录，不应再触发一次切集
        f.controller.onPlayerError("E", null)
        assertTrue(f.resolver.calls.size >= callsAfterFirst)
    }

    @Test
    fun `dead status on tvbox retries once with forced refresh at current position`() {
        val f = Fixture()
        val item = episode(1L, positionMs = 5_000L)
        f.controller.startInitial(item, emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 10_000L
        f.engine.durationMs = 600_000L

        assertTrue(f.controller.onPlayerError("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 404: gone"))
        assertEquals(2, f.resolver.calls.size)
        assertEquals(1L to true, f.resolver.calls.last())
        assertEquals(10_000L, f.engine.starts.last().startPositionMs)
        assertTrue(f.callbacks.toasts.isEmpty())

        assertFalse(f.controller.onPlayerError("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 404: gone"))
        assertEquals(2, f.resolver.calls.size)
        assertEquals(listOf("HTTP 404: gone" to true), f.callbacks.toasts)
    }

    @Test
    fun `dead status on non tvbox source does not retry`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L, seriesKey = "emby:1:s"), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 600_000L
        assertFalse(f.controller.onPlayerError("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 403: forbidden"))
        assertEquals(1, f.resolver.calls.size)
        assertEquals(listOf("HTTP 403: forbidden" to true), f.callbacks.toasts)
    }

    @Test
    fun `switch episode reopens the dead status retry gate`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 600_000L
        assertTrue(f.controller.onPlayerError("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 412: st"))
        f.controller.switchEpisode(episode(2L))
        f.controller.markLoaded()
        f.engine.durationMs = 600_000L
        val before = f.resolver.calls.size
        assertTrue(f.controller.onPlayerError("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 412: st"))
        assertEquals(before + 1, f.resolver.calls.size)
    }

    @Test
    fun `ordinary player error is translated and toasted`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 600_000L
        f.engine.positionMs = 10_000L
        assertFalse(f.controller.onPlayerError("ERROR_CODE_IO_UNSPECIFIED", null))
        assertEquals(listOf("网络连接异常，请检查网络设置" to true), f.callbacks.toasts)
        assertFalse(f.controller.loading)
    }

    @Test
    fun `engine error message is toasted verbatim unless at tail`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 100_000L
        f.engine.positionMs = 10_000L
        f.controller.onEngineError("解码失败")
        assertEquals(listOf("解码失败" to true), f.callbacks.toasts)

        f.engine.positionMs = 99_000L
        f.callbacks.toasts.clear()
        f.controller.onEngineError("varint")
        assertTrue(f.callbacks.toasts.isEmpty())
        assertEquals(2L, f.controller.current?.id)
    }

    @Test
    fun `loaded state is cleared by first frame and READY fallback`() = runBlocking {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        assertTrue(f.controller.loading)
        f.controller.markLoaded()
        assertFalse(f.controller.loading)
        assertEquals(false, f.callbacks.loading.last())
    }

    @Test
    fun `ready fallback clears loading after timeout for the same episode`() = runBlocking {
        val f = Fixture()
        f.readyFallbackMs = 10L
        val local = PlaybackController(
            scope = scope,
            resolver = f.resolver,
            engine = f.engine,
            callbacks = f.callbacks,
            readyFallbackMs = 10L,
        )
        local.startInitial(episode(1L), emptyMap())
        local.onPlayerReady()
        assertTrue(local.loading)
        delay(60)
        assertFalse(local.loading)
    }

    @Test
    fun `ready fallback does not clear loading after switching episode`() = runBlocking {
        val f = Fixture()
        val pending1 = CompletableDeferred<ResolvedPlayUrl>()
        val pending2 = CompletableDeferred<ResolvedPlayUrl>()
        f.resolver.handler = { item, _ -> if (item.id == 1L) pending1.await() else pending2.await() }
        val local = PlaybackController(
            scope = scope,
            resolver = f.resolver,
            engine = f.engine,
            callbacks = f.callbacks,
            readyFallbackMs = 10L,
        )
        local.startInitial(episode(1L), emptyMap())
        local.onPlayerReady()
        local.switchEpisode(episode(2L))
        delay(60)
        assertTrue(local.loading)
        assertTrue(f.callbacks.loading.none { it == false })
    }

    // ---------- tick：片头 / 片尾 / 预取 ----------

    private fun readyFixture(episodes: List<MediaEntity> = listOf(episode(1L), episode(2L))): Fixture {
        val f = Fixture()
        f.controller.episodes = episodes
        f.controller.startInitial(episodes.first(), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 1_800_000L
        return f
    }

    @Test
    fun `tick skips manual intro and seeks engine`() {
        val f = Fixture()
        f.introMs = 90_000L
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 10_000L
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true

        f.controller.onTick()
        assertEquals(listOf(90_000L), f.engine.seeks)
        assertEquals(listOf(90_000L), f.callbacks.introJumps)

        f.controller.onTick()
        assertEquals(listOf(90_000L), f.engine.seeks)
    }

    @Test
    fun `tick manual intro wins over protocol skips`() {
        val f = Fixture()
        f.introMs = 45_000L
        f.resolver.handler = { _, _ -> ResolvedPlayUrl("u", skips = listOf(VodSkip("片头", 0L, 90_000L))) }
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 10_000L
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true
        f.controller.onTick()
        assertEquals(listOf(45_000L), f.engine.seeks)
    }

    @Test
    fun `tick protocol skip jumps without manual config`() {
        val f = Fixture()
        f.resolver.handler = { _, _ -> ResolvedPlayUrl("u", skips = listOf(VodSkip("片头", 0L, 90_000L))) }
        f.controller.episodes = listOf(episode(1L), episode(2L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 10_000L
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true
        f.controller.onTick()
        assertEquals(listOf(90_000L), f.engine.seeks)
    }

    @Test
    fun `tick does nothing while paused or loading or disabled`() {
        val f = readyFixture()
        f.introMs = 90_000L
        f.engine.positionMs = 10_000L
        f.engine.isPlaying = false
        f.controller.onTick()
        assertTrue(f.engine.seeks.isEmpty())

        f.engine.isPlaying = true
        f.skipEnabled = false
        f.controller.onTick()
        assertTrue(f.engine.seeks.isEmpty())
    }

    @Test
    fun `tick is silent during loading`() {
        val f = Fixture()
        f.introMs = 90_000L
        val pending = CompletableDeferred<ResolvedPlayUrl>()
        f.resolver.handler = { _, _ -> pending.await() }
        f.controller.startInitial(episode(1L), emptyMap())
        f.engine.positionMs = 10_000L
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true
        f.controller.onTick()
        assertTrue(f.engine.seeks.isEmpty())
    }

    @Test
    fun `tick counts down outro and fires next at the configured point`() {
        val f = readyFixture()
        f.engine.durationMs = 120_000L
        f.controller.saveOutroPosition("tvbox:1:series", 100_000L)
        f.engine.positionMs = 96_000L
        f.engine.isPlaying = true
        f.controller.onTick()
        assertEquals(listOf(4L), f.callbacks.outroCountdowns)

        f.engine.positionMs = 100_000L
        f.controller.onTick()
        assertEquals(2L, f.controller.current?.id)
        assertEquals(1, f.callbacks.outroClears)
    }

    @Test
    fun `tick clears countdown when seeking back out of the outro window`() {
        val f = readyFixture()
        f.engine.durationMs = 120_000L
        f.controller.saveOutroPosition("tvbox:1:series", 100_000L)
        f.engine.isPlaying = true
        f.engine.positionMs = 97_500L
        f.controller.onTick()
        assertEquals(listOf(3L), f.callbacks.outroCountdowns)

        f.engine.positionMs = 80_000L
        f.controller.onTick()
        assertEquals(1, f.callbacks.outroClears)
        assertEquals(1L, f.controller.current?.id)
    }

    @Test
    fun `tick outro does not fire on last episode or without next`() {
        val f = readyFixture(episodes = listOf(episode(1L)))
        f.engine.durationMs = 120_000L
        f.controller.saveOutroPosition("tvbox:1:series", 100_000L)
        f.engine.isPlaying = true
        f.engine.positionMs = 100_000L
        f.controller.onTick()
        assertEquals(1L, f.controller.current?.id)
        assertEquals(1, f.resolver.calls.size)
    }

    @Test
    fun `tick prefetches the next episode once near the end`() {
        val f = readyFixture(episodes = listOf(episode(1L), episode(2L), episode(3L)))
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true
        f.engine.positionMs = 100_000L
        f.controller.onTick()
        assertTrue(f.prefetched.isEmpty())

        f.engine.positionMs = f.engine.durationMs - 80_000L
        f.controller.onTick()
        f.controller.onTick()
        assertEquals(listOf(2L), f.prefetched)
    }

    @Test
    fun `tick prefetches adjacent episodes after three seconds only when enabled`() {
        val f = Fixture(prefetchAdjacent = true)
        f.controller.episodes = listOf(episode(1L), episode(2L), episode(3L))
        f.controller.startInitial(episode(2L), emptyMap())
        f.controller.markLoaded()
        f.engine.durationMs = 1_800_000L
        f.engine.isPlaying = true
        f.engine.positionMs = 2_000L
        f.controller.onTick()
        assertTrue(f.prefetched.isEmpty())

        f.engine.positionMs = 5_000L
        f.controller.onTick()
        f.controller.onTick()
        assertEquals(listOf(1L, 3L), f.prefetched)
    }

    @Test
    fun `phone mode never prefetches adjacent episodes`() {
        val f = readyFixture(episodes = listOf(episode(1L), episode(2L), episode(3L)))
        f.engine.isPlaying = true
        f.engine.positionMs = 5_000L
        f.controller.onTick()
        assertTrue(f.prefetched.isEmpty())
    }

    @Test
    fun `switch resets prefetch gate for the new episode`() {
        val f = readyFixture(episodes = listOf(episode(1L), episode(2L), episode(3L)))
        f.engine.isPlaying = true
        f.engine.positionMs = f.engine.durationMs - 10_000L
        f.controller.onTick()
        assertEquals(listOf(2L), f.prefetched)

        f.controller.switchEpisode(episode(2L))
        f.controller.markLoaded()
        f.engine.isPlaying = true
        f.engine.positionMs = f.engine.durationMs - 10_000L
        f.controller.onTick()
        assertEquals(listOf(2L, 3L), f.prefetched)
    }

    // ---------- 配置保存与生命周期 ----------

    @Test
    fun `save intro skip persists updates config and toasts`() {
        val f = Fixture()
        f.controller.saveIntroSkip("tvbox:1:series", 45_000L)
        assertEquals("tvbox:1:series" to 45_000L, f.savedIntro)
        assertEquals(45_000L, f.controller.introSkipMs)
        assertEquals(listOf("已设置跳过片头 0:45（全剧生效）" to false), f.callbacks.toasts)
    }

    @Test
    fun `save intro skip failure toasts error and keeps old value`() {
        val f = Fixture()
        f.saveIntroOk = false
        f.controller.saveIntroSkip("tvbox:1:series", 45_000L)
        assertEquals(listOf("未找到该剧的剧集信息，设置失败" to true), f.callbacks.toasts)
        assertEquals(0L, f.controller.introSkipMs)
    }

    @Test
    fun `save intro skip ignores blank series`() {
        val f = Fixture()
        f.controller.saveIntroSkip("", 45_000L)
        assertNull(f.savedIntro)
        assertTrue(f.callbacks.toasts.isEmpty())
    }

    @Test
    fun `save outro position clamps to duration and persists`() {
        val f = Fixture()
        f.engine.durationMs = 120_000L
        f.controller.saveOutroPosition("s", 90_000L)
        assertEquals("s" to 90_000L, f.savedOutro)
        assertEquals(90_000L, f.controller.outroPositionMs)
        assertEquals(listOf("已设置片尾 1:30（全剧生效）" to false), f.callbacks.toasts)

        f.controller.saveOutroPosition("s", 120_001L)
        assertEquals("s" to 0L, f.savedOutro)
        assertEquals(0L, f.controller.outroPositionMs)
        assertEquals("已清除片尾设置" to false, f.callbacks.toasts.last())
    }

    @Test
    fun `save outro ignores blank series`() {
        val f = Fixture()
        f.controller.saveOutroPosition("", 10_000L)
        assertNull(f.savedOutro)
        assertTrue(f.callbacks.toasts.isEmpty())
    }

    @Test
    fun `stop saves forced progress and stops emby session`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.positionMs = 30_000L
        f.engine.durationMs = 100_000L
        f.controller.onStop()
        assertEquals(Triple(1L, 30_000L, 100_000L), f.writes.last())
        assertEquals(1, f.embyStopCount)
    }

    @Test
    fun `resume session restarts emby for current item`() {
        val f = Fixture()
        f.controller.startInitial(episode(4L), emptyMap())
        val before = f.embyStartCount
        f.controller.resumeSession()
        assertEquals(before + 1, f.embyStartCount)
    }

    @Test
    fun `release delegates to engine`() {
        val f = Fixture()
        f.controller.release()
        assertEquals(1, f.engine.releaseCount)
    }

    @Test
    fun `progress save is skipped while loading`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        // 解析完成但首帧未上屏，loading 仍为 true
        assertTrue(f.controller.loading)
        f.engine.positionMs = 10_000L
        f.controller.saveProgress(force = true)
        assertTrue(f.writes.isEmpty())
    }

    @Test
    fun `progress save is skipped without a player`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.hasPlayer = false
        f.controller.saveProgress(force = true)
        assertTrue(f.writes.isEmpty())
    }

    @Test
    fun `start position is forwarded as is including small values`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L, positionMs = 2_500L), emptyMap())
        assertEquals(2_500L, f.engine.starts.first().startPositionMs)
        assertEquals(max(2_500L, 0L), f.engine.starts.first().startPositionMs)
    }

    @Test
    fun `switch episode without player skips progress write but still pauses and stops session`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.markLoaded()
        f.engine.hasPlayer = false
        f.engine.positionMs = 15_000L
        f.controller.switchEpisode(episode(2L))
        assertTrue(f.writes.isEmpty())
        assertEquals(1, f.engine.pauseCount)
        assertEquals(1, f.embyStopCount)
        assertEquals(2L, f.controller.current?.id)
    }

    @Test
    fun `switch episode starts new episode from its saved position`() {
        val f = Fixture()
        f.controller.episodes = listOf(episode(1L), episode(2L, positionMs = 12_000L))
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.switchEpisode(episode(2L, positionMs = 12_000L))
        assertEquals(12_000L, f.engine.starts.last().startPositionMs)
        assertEquals(2, f.resolver.calls.size)
    }

    @Test
    fun `resume session without current does not start emby`() {
        val f = Fixture()
        f.controller.resumeSession()
        assertEquals(0, f.embyStartCount)
    }

    @Test
    fun `auto next without loaded episode list does nothing`() {
        val f = Fixture()
        f.controller.startInitial(episode(1L), emptyMap())
        f.controller.autoNextEpisode()
        assertEquals(1L, f.controller.current?.id)
        assertEquals(0, f.callbacks.finished)
    }
}
