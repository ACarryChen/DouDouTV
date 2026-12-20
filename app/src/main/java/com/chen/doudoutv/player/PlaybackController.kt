package com.chen.doudoutv.player

import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.ui.detail.fmtIntroMs
import com.chen.doudoutv.ui.player.IntroOutroPolicy
import com.chen.doudoutv.ui.player.OutroSkipController
import com.chen.doudoutv.ui.player.SkipJumpController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 播放地址解析：data 层实现，测试用假解析器 */
internal fun interface PlayUrlResolver {
    suspend fun resolve(item: MediaEntity, forceRefresh: Boolean): TvBoxClient.ResolvedPlayUrl
}

/**
 * 播放引擎适配：Media3 classic 与 FongMi 舱各一份实现。
 *
 * 控制器只关心「把解析出来的地址交给引擎起播」；换不换播放器、怎么装 MediaItem、
 * 首帧/错误回调如何挂，都收在引擎实现里。
 */
internal interface PlaybackEngine {
    val hasPlayer: Boolean
    val positionMs: Long
    val durationMs: Long
    val bufferedPositionMs: Long
    val isPlaying: Boolean

    /**
     * 起播（或换地址）。
     * @return false 表示引擎暂时拿不到播放器，调用方应撤掉装载态
     */
    fun start(
        item: MediaEntity,
        url: String,
        headers: Map<String, String>,
        startPositionMs: Long,
        speed: Float,
    ): Boolean

    fun pause()
    fun seekTo(positionMs: Long)
    fun release()
}

/**
 * 播放会话控制器（双端共用）：
 * 起播 / 切集 / 解析代数闸门 / 片头片尾配置 / 死链重试 / 片尾容错 / 连播 / 预取 / 进度与 Emby 收尾。
 *
 * Activity 只保留播放器视图、手势/遥控器与 UI 状态，不再各自维护一份会话时序。
 */
internal class PlaybackController(
    private val scope: CoroutineScope,
    private val resolver: PlayUrlResolver,
    private val engine: PlaybackEngine,
    private val callbacks: Callbacks = object : Callbacks {},
    private val progressWriter: ProgressWriter? = null,
    private val skipEnabled: () -> Boolean = { true },
    private val speed: () -> Float = { 1f },
    private val loadIntroMs: suspend (String) -> Long = { 0L },
    private val loadOutroMs: (String) -> Long = { 0L },
    private val saveIntroMs: suspend (String, Long) -> Boolean = { _, _ -> true },
    private val saveOutroMs: (String, Long) -> Unit = { _, _ -> },
    private val embyStart: (Long) -> Unit = {},
    private val embyStop: () -> Unit = {},
    private val prefetchUrl: suspend (MediaEntity) -> Unit = {},
    private val prefetchAdjacent: Boolean = false,
    private val readyFallbackMs: Long = 1_200L,
) {

    interface Callbacks {
        fun onLoadingChanged(loading: Boolean) {}
        fun onCurrentChanged(item: MediaEntity, episodeSwitch: Boolean) {}
        fun onIntroConfigChanged(introSkipMs: Long, outroPositionMs: Long, skips: List<TvBoxClient.VodSkip>) {}
        fun onToast(text: String, isError: Boolean) {}
        fun onIntroSkipped(jumpMs: Long) {}
        fun onOutroCountdown(seconds: Long) {}
        fun onOutroClearCountdown() {}
        fun onPlaybackFinished() {}
    }

    var current: MediaEntity? = null
        private set
    var resolvedUrl: String = ""
        private set
    var resolvedHeaders: Map<String, String> = emptyMap()
        private set
    var episodes: List<MediaEntity> = emptyList()
    var loading: Boolean = true
        private set
    var introSkipMs: Long = 0L
        private set
    var outroPositionMs: Long = 0L
        private set
    var introSkips: List<TvBoxClient.VodSkip> = emptyList()
        private set

    private var baseHeaders: Map<String, String> = emptyMap()
    private var introLoadedKey: String? = null
    private var playGeneration = 0
    private var endedEpisodeId = 0L
    private var deadStatusRetriedId = 0L
    private var prefetchedFor = 0L
    private var adjacentPrefetchedFor = 0L

    private val skipController = SkipJumpController()
    private val outroSkip = OutroSkipController()
    private var tickerJob: Job? = null

    /** 首次进入：固定本次播放会话的基础请求头（如 Emby 鉴权） */
    fun startInitial(
        item: MediaEntity,
        headers: Map<String, String>,
        startPositionMs: Long = item.positionMs,
    ) {
        baseHeaders = headers
        deadStatusRetriedId = 0L
        current = item
        callbacks.onCurrentChanged(item, episodeSwitch = false)
        playInternal(item, startPositionMs, forceRefresh = false)
    }

    /** 切集：先落上一集进度、停会话、暂停播放器，再切到新一集解析 */
    fun switchEpisode(episode: MediaEntity) {
        saveProgress(force = true)
        embyStop()
        engine.pause()
        current = episode
        deadStatusRetriedId = 0L
        outroSkip.reset()
        callbacks.onCurrentChanged(episode, episodeSwitch = true)
        playInternal(episode, episode.positionMs, forceRefresh = false)
    }

    fun playNext(): Boolean {
        val next = EpisodeQueue.next(episodes, current?.id) ?: return false
        if (next.id == current?.id) return false
        switchEpisode(next)
        return true
    }

    fun playPrevious(): Boolean {
        val prev = EpisodeQueue.previous(episodes, current?.id) ?: return false
        if (prev.id == current?.id) return false
        switchEpisode(prev)
        return true
    }

    /** 播完自动接下一集：只在当前线路内往下走，末集不循环 */
    fun autoNextEpisode() {
        val idx = EpisodeQueue.indexOf(episodes, current?.id)
        if (idx < 0 || idx >= episodes.size - 1) {
            if (idx >= 0) callbacks.onPlaybackFinished()
            return
        }
        switchEpisode(episodes[idx + 1])
    }

    /** 播放器 STATE_ENDED：同一集只放行一次（防旧实例迟到的 ENDED 多跳一集） */
    fun onPlaybackEnded() {
        val item = current ?: return
        if (endedEpisodeId == item.id) return
        endedEpisodeId = item.id
        autoNextEpisode()
    }

    /** 首帧上屏：撤装载态 */
    fun markLoaded() {
        setLoading(false)
    }

    /** READY 兜底：纯音频流等等不到首帧回调的片子，1.2 秒后撤装载态 */
    fun onPlayerReady() {
        if (!loading) return
        val readyEpisodeId = current?.id ?: return
        scope.launch {
            delay(readyFallbackMs)
            if (loading && current?.id == readyEpisodeId) setLoading(false)
        }
    }

    /**
     * Media3 播放错误：片尾容错 → 死链重试一次 → 翻译后提示。
     * @return true 表示已按容错/重试消化，调用方不再弹错误
     */
    fun onPlayerError(errorCodeName: String, causeMessage: String?): Boolean {
        setLoading(false)
        val item = current
        if (PlaybackFailurePolicy.isTailSourceError(
                engine.durationMs, engine.positionMs, engine.bufferedPositionMs
            )
        ) {
            handleTailError()
            return true
        }
        if (PlaybackFailurePolicy.isDeadStatus(causeMessage) &&
            item != null && item.seriesKey.startsWith("tvbox:") &&
            deadStatusRetriedId != item.id
        ) {
            deadStatusRetriedId = item.id
            playInternal(item, maxOf(engine.positionMs, item.positionMs), forceRefresh = true)
            return true
        }
        callbacks.onToast(PlaybackFailurePolicy.translate(errorCodeName, causeMessage), isError = true)
        return false
    }

    /** FongMi 舱回调的错误文本（已经是可读中文，只做片尾容错） */
    fun onEngineError(message: String) {
        setLoading(false)
        if (PlaybackFailurePolicy.isTailSourceError(
                engine.durationMs, engine.positionMs, engine.bufferedPositionMs
            )
        ) {
            handleTailError()
            return
        }
        callbacks.onToast(message, isError = true)
    }

    /**
     * 500ms playback tick：片头跳过、片尾倒计时/自动切集、片尾预热。
     * 装载期间不动作（播放器还挂着上一集）。
     */
    fun onTick() {
        val cur = current ?: return
        if (loading) return
        val pos = engine.positionMs.coerceAtLeast(0L)
        val dur = engine.durationMs.takeIf { it > 0L } ?: 0L
        val playing = engine.isPlaying

        if (playing) maybePrefetch(cur, pos, dur)

        val jump = skipController.nextJump(
            enabled = skipEnabled(),
            introMs = introSkipMs,
            skips = introSkips,
            episodeId = cur.id,
            position = pos,
            duration = dur,
            isPlaying = playing,
        )
        var effectivePos = pos
        if (jump != null) {
            engine.seekTo(jump)
            effectivePos = jump
            callbacks.onIntroSkipped(jump)
        }

        val hasNext = EpisodeQueue.next(episodes, cur.id) != null
        when (val action = outroSkip.nextAction(
            enabled = skipEnabled(),
            episodeId = cur.id,
            positionMs = effectivePos,
            durationMs = dur,
            isPlaying = playing,
            outroPositionMs = outroPositionMs,
            hasNext = hasNext,
        )) {
            OutroSkipController.Action.None -> Unit
            OutroSkipController.Action.ClearCountdown -> callbacks.onOutroClearCountdown()
            is OutroSkipController.Action.Countdown -> callbacks.onOutroCountdown(action.seconds)
            OutroSkipController.Action.FireNext -> {
                callbacks.onOutroClearCountdown()
                val next = EpisodeQueue.next(episodes, cur.id)
                if (next != null) switchEpisode(next)
            }
        }
    }

    /** 手机端由控制器自己起 500ms 轮询；电视端已有进度 ticker，直接调 [onTick] */
    fun startTicker(intervalMs: Long = 500L) {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(intervalMs)
                onTick()
            }
        }
    }

    fun saveProgress(force: Boolean = false) {
        val item = current ?: return
        val writer = progressWriter ?: return
        if (!engine.hasPlayer) return
        writer.save(
            itemId = item.id,
            positionMs = engine.positionMs.coerceAtLeast(0L),
            durationMs = engine.durationMs.takeIf { it > 0L } ?: 0L,
            force = force,
            loading = loading,
        )
    }

    /** 离开播放 / 退后台：落进度、停 Emby 会话 */
    fun onStop() {
        saveProgress(force = true)
        embyStop()
    }

    /** 回到前台续上 Emby 会话 */
    fun resumeSession() {
        current?.let { embyStart(it.id) }
    }

    fun saveIntroSkip(seriesKey: String, ms: Long) {
        if (seriesKey.isBlank()) return
        scope.launch {
            val ok = runCatching { saveIntroMs(seriesKey, ms) }.getOrDefault(false)
            if (!ok) {
                callbacks.onToast("未找到该剧的剧集信息，设置失败", isError = true)
                return@launch
            }
            introSkipMs = ms
            introLoadedKey = seriesKey
            callbacks.onIntroConfigChanged(introSkipMs, outroPositionMs, introSkips)
            callbacks.onToast(
                if (ms > 0L) "已设置跳过片头 ${fmtIntroMs(ms)}（全剧生效）" else "已清除片头设置",
                isError = false,
            )
        }
    }

    fun saveOutroPosition(seriesKey: String, posMs: Long) {
        if (seriesKey.isBlank()) return
        val safePos = IntroOutroPolicy.safeOutroPosition(posMs, engine.durationMs)
        saveOutroMs(seriesKey, safePos)
        outroPositionMs = safePos
        callbacks.onIntroConfigChanged(introSkipMs, outroPositionMs, introSkips)
        callbacks.onToast(
            if (safePos > 0L) "已设置片尾 ${fmtIntroMs(safePos)}（全剧生效）" else "已清除片尾设置",
            isError = false,
        )
    }

    fun release() {
        tickerJob?.cancel()
        tickerJob = null
        engine.release()
    }

    private fun playInternal(item: MediaEntity, startPositionMs: Long, forceRefresh: Boolean) {
        if (item.uri.isBlank()) {
            setLoading(false)
            callbacks.onToast("该条目没有可播放地址（可能需要在详情页重新加载）", isError = true)
            return
        }
        setLoading(true)
        endedEpisodeId = 0L
        prefetchedFor = 0L
        adjacentPrefetchedFor = 0L
        outroSkip.reset()
        introSkips = emptyList()
        resolvedUrl = ""
        resolvedHeaders = emptyMap()

        val gen = ++playGeneration
        scope.launch {
            val resolved = try {
                resolver.resolve(item, forceRefresh)
            } catch (t: Throwable) {
                if (gen == playGeneration) {
                    callbacks.onToast(t.message ?: "云盘解析失败", isError = true)
                }
                null
            }
            if (resolved == null) {
                if (gen == playGeneration) setLoading(false)
                return@launch
            }
            if (gen != playGeneration) return@launch

            loadIntroConfig(item.seriesKey)
            introSkips = resolved.skips
            callbacks.onIntroConfigChanged(introSkipMs, outroPositionMs, introSkips)

            val mergedHeaders = baseHeaders + resolved.headers
            resolvedUrl = resolved.url
            resolvedHeaders = mergedHeaders
            val accepted = engine.start(item, resolved.url, mergedHeaders, startPositionMs, speed())
            if (!accepted && gen == playGeneration) setLoading(false)
        }
        embyStart(item.id)
    }

    private suspend fun loadIntroConfig(seriesKey: String) {
        if (seriesKey.isBlank()) {
            introSkipMs = 0L
            outroPositionMs = 0L
            introLoadedKey = null
            return
        }
        if (introLoadedKey == seriesKey) return
        introSkipMs = runCatching { loadIntroMs(seriesKey) }.getOrDefault(0L)
        outroPositionMs = runCatching { loadOutroMs(seriesKey) }.getOrDefault(0L)
        introLoadedKey = seriesKey
    }

    private fun handleTailError() {
        val item = current ?: return
        if (endedEpisodeId == item.id) return
        endedEpisodeId = item.id
        saveProgress(force = true)
        autoNextEpisode()
    }

    private fun maybePrefetch(cur: MediaEntity, pos: Long, dur: Long) {
        if (prefetchAdjacent && adjacentPrefetchedFor != cur.id && pos >= 3_000L) {
            adjacentPrefetchedFor = cur.id
            val neighbors = EpisodeQueue.neighbors(episodes, cur.id)
            if (neighbors.isNotEmpty()) {
                scope.launch {
                    for (ep in neighbors) runCatching { prefetchUrl(ep) }
                }
            }
        }
        if (prefetchedFor == cur.id) return
        if (!EpisodeQueue.shouldPrefetch(dur, pos, PREFETCH_REMAINING_MS)) return
        prefetchedFor = cur.id
        val next = EpisodeQueue.next(episodes, cur.id) ?: return
        scope.launch { runCatching { prefetchUrl(next) } }
    }

    private fun setLoading(on: Boolean) {
        loading = on
        callbacks.onLoadingChanged(on)
    }

    companion object {
        /** 距结尾多少毫秒预热下一集：解析本身要 8 秒左右，留足余量又不至于提前太久失效 */
        private const val PREFETCH_REMAINING_MS = 90_000L
    }
}
