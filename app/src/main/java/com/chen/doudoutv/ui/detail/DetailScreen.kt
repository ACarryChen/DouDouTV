package com.chen.doudoutv.ui.detail

import com.chen.doudoutv.core.fmtIntroMs
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.chen.doudoutv.MainActivity
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.emby.EmbyClient
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.model.splitCastNames
import com.chen.doudoutv.data.tmdb.ScrapeCategory
import com.chen.doudoutv.data.tmdb.ScrapeTitle
import com.chen.doudoutv.player.PlayerFactory
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.components.phoneGlass
import com.chen.doudoutv.ui.components.glassChipBorder
import com.chen.doudoutv.ui.components.glassChipContainer
import com.chen.doudoutv.ui.components.LocalEffect
import com.chen.doudoutv.ui.components.PhoneEffect
import com.chen.doudoutv.ui.components.AppButton
import com.chen.doudoutv.ui.components.AppButtonVariant
import com.chen.doudoutv.ui.components.ButtonMaterial
import com.chen.doudoutv.ui.components.EpisodeStill
import com.chen.doudoutv.ui.components.FormatBadgesRow
import com.chen.doudoutv.ui.components.GlassBarClearance
import com.chen.doudoutv.ui.components.badgeInfoFor
import com.chen.doudoutv.ui.components.matchEpisodeInSource
import com.chen.doudoutv.ui.components.sortedByEpisodeName
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 详情页控件的磨砂材质。
 *
 * 暗色页底是海报暗调渐变（下半屏亮度只有 0.14~0.34），实心 Surface/SurfaceHi
 * 铺上去和背景几乎同色，按钮看着就是一块块黑；改用半透明白磨砂 + 发丝描边。
 * 浅色页底是同一张海报提亮后的粉彩，白磨砂会融进底色，换成同结构的淡黑磨砂。
 * 暗色档数值与原来完全一致。
 */
private val DetailGlassStops: List<Color>
    @Composable get() = if (AppColors.lightOn()) listOf(
        Color.Black.copy(alpha = 0.065f),
        Color.Black.copy(alpha = 0.03f)
    ) else listOf(
        Color.White.copy(alpha = 0.16f),
        Color.White.copy(alpha = 0.08f)
    )
private val DetailGlassEdge: Brush
    @Composable get() = Brush.verticalGradient(
        if (AppColors.lightOn()) listOf(
            Color.Black.copy(alpha = 0.16f),
            Color.Black.copy(alpha = 0.07f)
        ) else listOf(
            Color.White.copy(alpha = 0.32f),
            Color.White.copy(alpha = 0.15f)
        )
    )

/**
 * 详情页正文三级字与次级表面：直接跟随全局颜色模式令牌。
 * 暗色档数值与原先固定值一致（#F4F4F4 / #A3A3A3 / #747474 / #1F1F1F），
 * 浅色档自动翻成近黑字与米灰底；全屏海报查看器（恒暗）不走这套令牌。
 */
private val PageTextPrimary: Color
    @Composable get() = AppColors.TextPrimary
private val PageTextSecondary: Color
    @Composable get() = AppColors.TextSecondary
private val PageTextTertiary: Color
    @Composable get() = AppColors.TextTertiary
private val PageSurfaceHi: Color
    @Composable get() = AppColors.SurfaceHi
/** 详情页 FilterChip 圆角：与材质裁剪共用，保证非经典档玻璃底与 chip 轮廓一致 */
private val DetailChipShape = RoundedCornerShape(8.dp)
/** 底部面板顶部圆角：Sheet shape 与玻璃底共用，避免圆角错位 */
private val DetailSheetShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)

/**
 * 剧集/电影详情页（沉浸式头图形态）。
 *
 * 结构自上而下：
 *   backdrop 沉浸头图（渐变沉底，返回键浮于其上）
 *   → 海报 + 标题 + 评分/年份/类型
 *   → 播放按钮 + 剧情简介
 *   → 季切换（仅剧集）
 *   → 分集网格
 *
 * TVBox 来源有个特殊点：列表（homeContent）不含播放地址，必须进详情时才请求 detailContent。
 * 因此首次进入会先拉一次详情，这段时间显示加载态。
 */
@Composable
fun DetailScreen(
    vm: LibraryViewModel,
    mediaId: Long,
    isTv: Boolean,
    onPlay: (Long) -> Unit,
    onCategoryVodId: ((sourceId: Long, siteKey: String, typeId: String, typeName: String) -> Unit)? = null,
    onPosterFullscreenChange: ((Boolean) -> Unit)? = null
) {
    var media by remember { mutableStateOf<MediaEntity?>(null) }
    var episodes by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }

    /** 当前条目是否来自 Emby：只有 Emby 分集走剧照缩略图卡，TVBox 保持原文字行 */
    var isEmbySource by remember(mediaId) { mutableStateOf(false) }

    /**
     * 从「继续观看」进来、页面改绑到剧集壳之后，记住用户真正在看的那条分集。
     * 剧集壳自己没有可播地址，主按钮的播放目标仍要落回这一集。
     * 其他入口进来时恒为 null，播放目标照旧由 playTarget 从选集里挑。
     */
    var resumeEpisode by remember(mediaId) { mutableStateOf<MediaEntity?>(null) }

    var loading by remember { mutableStateOf(true) }
    var selectedSeason by remember { mutableStateOf(0) }

    /** TVBox 多播放源（云盘/线路）：全部可选源 + 当前选中的源名 */
    var playSources by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedPlaySource by remember { mutableStateOf<String>("") }

    /** 播放源 chips 的滚动状态：切换线路时把当前选中项滚进可见区域 */
    val playSourceListState = rememberLazyListState()

    /** 「跳过片头」预设面板（底部弹层）显隐 */
    var showSkipSheet by remember { mutableStateOf(false) }

    var showMoreMenu by remember { mutableStateOf(false) }
    var showScrapeSheet by remember { mutableStateOf(false) }
    var scrapeSubmitting by remember { mutableStateOf(false) }
    var scrapeError by remember { mutableStateOf("") }
    var manualTmdb by remember(mediaId) { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    // ---------- 双层海报状态 ----------
    // 底层 PosterLayer 固定不滚动，只做 scale；上层 InfoLayer 是全页唯一滚动容器，
    // 全屏进入/退出时只有 InfoLayer 做 translationY 位移。
    var posterFullscreen by remember(mediaId) { mutableStateOf(false) }
    /** 1 = 详情层完全可见（初始态），0 = 详情层滑出屏幕、露出全屏海报 */
    val posterExitProgress = remember(mediaId) { Animatable(1f) }
    /** 详情页顶部下拉进度 0..1：驱动头图放大，松手过阈值进入全屏 */
    var posterPull by remember(mediaId) { mutableFloatStateOf(0f) }
    /** 全屏底部的退出拖拽状态（拖拽期间用 posterDragProgress 代替 Animatable 值） */
    var posterDragging by remember(mediaId) { mutableStateOf(false) }
    var posterDragProgress by remember(mediaId) { mutableFloatStateOf(0f) }
    var showPosterGestureHint by remember(mediaId) { mutableStateOf(false) }
    val detailListState = rememberLazyListState()

    val currentOnPosterFullscreenChange by rememberUpdatedState(onPosterFullscreenChange)
    LaunchedEffect(posterFullscreen) {
        currentOnPosterFullscreenChange?.invoke(posterFullscreen)
    }
    DisposableEffect(Unit) {
        onDispose { currentOnPosterFullscreenChange?.invoke(false) }
    }

    // 详情页期间把 MainActivity 的 finish() 拦下来：爬虫壳拉详情（网盘线路）时会顺手结束宿主，
    // 不拦就会「点详情直接闪退」。
    DisposableEffect(Unit) {
        MainActivity.detailVisible = true
        onDispose { MainActivity.detailVisible = false }
    }

    /** Emby 刮削信息（导演/演员/分级/工作室） */
    var scraped by remember { mutableStateOf<EmbyClient.ItemDetail?>(null) }

    /** TMDB 刮削信息（海报/背景图/Logo/评分/简介/演职员），作为 Emby 的补充 */
    var tmdb by remember { mutableStateOf<com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult?>(null) }

    val fullscreenPosters = remember(
        tmdb?.posterUrls, tmdb?.posterUrl,
        media?.posterUrl, media?.backdropUrl
    ) { buildFullscreenPosters(tmdb, media) }
    val posterPagerState = rememberPagerState(
        pageCount = { fullscreenPosters.size.coerceAtLeast(1) }
    )

    // 详情页当前海报：全屏翻页 / 退出详情页时持久化，下次进同一条目恢复上次看的那张
    val posterStoreKey = media?.id ?: mediaId
    var selectedPosterUrl by remember(mediaId) { mutableStateOf("") }
    var activePosterIndex by remember(mediaId) { mutableIntStateOf(0) }
    var posterRestoreApplied by remember(mediaId) { mutableStateOf(false) }

    // 列表可能晚到（刮削/手动刮削）：恢复逻辑可重跑，直到已保存海报命中或被用户新选择覆盖
    LaunchedEffect(fullscreenPosters, loading, posterStoreKey) {
        if (loading) return@LaunchedEffect
        if (fullscreenPosters.isEmpty()) {
            activePosterIndex = 0
            selectedPosterUrl = ""
            return@LaunchedEffect
        }
        if (posterRestoreApplied) {
            val selectedIndex = fullscreenPosters.indexOf(selectedPosterUrl)
            if (selectedIndex < 0) {
                activePosterIndex = 0
                selectedPosterUrl = fullscreenPosters.first()
                if (posterPagerState.currentPage != 0) posterPagerState.scrollToPage(0)
            } else {
                activePosterIndex = selectedIndex
                if (posterPagerState.currentPage != selectedIndex) {
                    posterPagerState.scrollToPage(selectedIndex)
                }
            }
            return@LaunchedEffect
        }
        val saved = Prefs.detailPoster(posterStoreKey).trim()
        val savedIndex = if (saved.isNotBlank()) fullscreenPosters.indexOf(saved) else -1
        when {
            savedIndex >= 0 -> {
                activePosterIndex = savedIndex
                selectedPosterUrl = fullscreenPosters[savedIndex]
                if (posterPagerState.currentPage != savedIndex) {
                    posterPagerState.scrollToPage(savedIndex)
                }
                posterRestoreApplied = true
            }
            saved.isBlank() -> {
                activePosterIndex = 0
                selectedPosterUrl = fullscreenPosters.first()
                if (posterPagerState.currentPage != 0) posterPagerState.scrollToPage(0)
                posterRestoreApplied = true
            }
            else -> {
                // 已保存的海报不在当前列表里：先用第一张兜底，等列表刷新后再匹配
                activePosterIndex = 0
                selectedPosterUrl = fullscreenPosters.first()
            }
        }
    }

    LaunchedEffect(posterPagerState, fullscreenPosters, posterStoreKey) {
        if (fullscreenPosters.isEmpty()) return@LaunchedEffect
        var lastPage = posterPagerState.currentPage
        snapshotFlow { posterPagerState.currentPage }.collect { page ->
            if (page == lastPage) return@collect
            lastPage = page
            val idx = page.coerceIn(0, fullscreenPosters.size - 1)
            val url = fullscreenPosters.getOrNull(idx) ?: return@collect
            activePosterIndex = idx
            selectedPosterUrl = url
            posterRestoreApplied = true
            Prefs.putDetailPoster(posterStoreKey, url)
        }
    }
    val latestSelectedPoster by rememberUpdatedState(selectedPosterUrl)
    val latestPosterStoreKey by rememberUpdatedState(posterStoreKey)
    DisposableEffect(Unit) {
        onDispose {
            if (latestSelectedPoster.isNotBlank()) {
                Prefs.putDetailPoster(latestPosterStoreKey, latestSelectedPoster)
            }
        }
    }
    val posterArtUrl = selectedPosterUrl
        .ifBlank {
            fullscreenPosters.getOrNull(activePosterIndex.coerceIn(
                0,
                (fullscreenPosters.size - 1).coerceAtLeast(0)
            )).orEmpty()
        }
        .ifBlank {
            tmdb?.posterUrl.orEmpty()
                .ifBlank { media?.posterUrl.orEmpty() }
                .ifBlank { tmdb?.backdropUrl.orEmpty().ifBlank { media?.backdropUrl.orEmpty() } }
        }

    // 下拉进全屏的位移目标：让标题（名字）从海报底部下滑到屏高 75% 的位置
    val density = LocalDensity.current
    val fallbackPullTargetPx = with(density) { 200.dp.toPx() }
    val minPullTargetPx = with(density) { 48.dp.toPx() }
    val exitFlingVelocityPx = with(density) { 320.dp.toPx() }
    var detailRootTopPx by remember(mediaId) { mutableFloatStateOf(0f) }
    var detailRootHeightPx by remember(mediaId) { mutableFloatStateOf(0f) }
    var nameBottomInRootPx by remember(mediaId) { mutableFloatStateOf(0f) }
    val pullTargetPx = remember(
        detailRootHeightPx, detailRootTopPx, nameBottomInRootPx,
        fallbackPullTargetPx, minPullTargetPx
    ) {
        if (detailRootHeightPx > 0f && nameBottomInRootPx > 0f) {
            val nameBottomAtRest = nameBottomInRootPx - detailRootTopPx
            (detailRootHeightPx * 0.75f - nameBottomAtRest).coerceAtLeast(minPullTargetPx)
        } else {
            fallbackPullTargetPx
        }
    }

    fun enterPosterFullscreen() {
        if (posterFullscreen || fullscreenPosters.isEmpty()) return
        posterFullscreen = true
        posterDragging = false
        showPosterGestureHint = true
        val targetPage = activePosterIndex.coerceIn(0, fullscreenPosters.size - 1)
        if (posterPagerState.currentPage != targetPage) {
            scope.launch { posterPagerState.scrollToPage(targetPage) }
        }
        scope.launch {
            posterExitProgress.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 460f)
            )
            // 全屏期间把详情列表归零，退出后正好回到详情页初始状态
            detailListState.scrollToItem(0)
        }
        scope.launch {
            animate(
                initialValue = posterPull,
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 460f)
            ) { value, _ -> posterPull = value.coerceIn(0f, 1f) }
        }
    }

    fun settlePosterExitDrag(complete: Boolean, velocityY: Float = 0f) {
        if (!posterDragging) return
        val start = posterDragProgress.coerceIn(0f, 1f)
        val target = if (complete) 1f else 0f
        val initialVelocity = (-velocityY / detailRootHeightPx.coerceAtLeast(1f)).coerceIn(-8f, 8f)
        showPosterGestureHint = false
        scope.launch {
            posterExitProgress.snapTo(start)
            posterDragging = false
            posterExitProgress.animateTo(
                targetValue = target,
                initialVelocity = initialVelocity,
                animationSpec = spring(
                    dampingRatio = if (complete) 0.86f else 0.80f,
                    stiffness = 460f
                )
            )
            if (complete) posterFullscreen = false
        }
    }

    fun exitPosterFullscreen() {
        if (!posterFullscreen) return
        if (posterDragging) {
            settlePosterExitDrag(complete = true)
            return
        }
        showPosterGestureHint = false
        val start = posterExitProgress.value.coerceIn(0f, 1f)
        scope.launch {
            posterExitProgress.snapTo(start)
            posterDragging = false
            posterExitProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 460f)
            )
            posterFullscreen = false
        }
    }

    BackHandler(enabled = posterFullscreen) { exitPosterFullscreen() }

    LaunchedEffect(posterFullscreen, mediaId) {
        if (posterFullscreen) {
            showPosterGestureHint = true
            delay(2800)
            showPosterGestureHint = false
        } else {
            showPosterGestureHint = false
        }
    }

    val posterPullConnection = remember(detailListState, fullscreenPosters, pullTargetPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!posterFullscreen && available.y > 0f &&
                    detailListState.firstVisibleItemIndex == 0 &&
                    detailListState.firstVisibleItemScrollOffset == 0
                ) {
                    posterPull = (posterPull + available.y / pullTargetPx).coerceIn(0f, 1f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!posterFullscreen && posterPull > 0f) {
                    if (posterPull >= POSTER_PULL_ENTER_THRESHOLD) {
                        enterPosterFullscreen()
                    } else {
                        val pullVelocity = (available.y / pullTargetPx).coerceIn(-6f, 6f)
                        animate(
                            initialValue = posterPull,
                            targetValue = 0f,
                            initialVelocity = pullVelocity,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f)
                        ) { value, _ -> posterPull = value.coerceIn(0f, 1f) }
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    /**
     * 海报主色：驱动整页背景渐变，营造沉浸感。
     *
     * 初值不再是 Color.Unspecified。Unspecified 会走到「近黑兜底色」分支，
     * 而真正的取色必须等海报图片下载解码完成（国内直连 TMDB 图片常常要好几秒），
     * 于是用户看到的就是「刚进详情页海报下方一片黑，滑动一下颜色才出来」。
     * 这里在组合阶段就用库里已有的条目算出一个确定的主色，保证第一帧就有色：
     *   1. 上次算过并落盘的主色（最快，零成本）
     *   2. 内存里 FocusColorCache 的封面主色
     *   3. 标题哈希色（永远有结果，且同一部片每次进去颜色一致）
     * 图片解码完成后会被真实封面主色平滑替换，用户只会看到一次渐变收敛。
     */
    // 注意：这里不能用 vm.mediaOf()，那是 suspend 函数，组合阶段调用会编译不过。
    // 单行订阅这一条媒体（不订阅整库：整表 Flow 每次失效都要把全部条目重读进内存，
    // 而详情页只需要这颗种子色）；库数据晚于首帧到达时 flow 会补发，remember 的 key
    // 跟着标题变，初值自动补上正确颜色，不会停在兜底黑。
    val seedMedia by remember(mediaId) { vm.seedMediaFlow(mediaId) }
        .collectAsStateWithLifecycle(initialValue = null)
    var dominantColor by remember(mediaId, seedMedia?.title) {
        mutableStateOf(
            seedMedia?.let { seed ->
                val seedUrl = seed.posterUrl.ifBlank { seed.backdropUrl }
                // 主色按海报 URL 缓存/落盘：按标题存会在同名不同片、换海报时串色
                val persisted = if (seedUrl.isNotBlank() && !isTv) {
                    Prefs.detailTone(seedUrl).takeIf { it != 0 }
                } else {
                    Prefs.detailTone(seed.title).takeIf { it != 0 }
                }
                if (persisted != null) Color(persisted)
                else FocusColorCache.get(seedUrl)
                    ?: if (isTv) fallbackColorFromTitle(seed.title) else AppColors.BrandBase
            } ?: if (isTv) fallbackColorFromTitle(seedMedia?.title.orEmpty()) else AppColors.BrandBase
        )
    }

    LaunchedEffect(mediaId) {
        loading = true
        scraped = null
        tmdb = null
        manualTmdb = false
        showMoreMenu = false
        showScrapeSheet = false
        scrapeError = ""
        val route = runCatching { vm.resolveTvBoxRoute(mediaId) }.getOrNull()
        var id = route?.mediaId ?: mediaId
        var m = vm.mediaOf(id)
        route?.category?.let { category ->
            if (onCategoryVodId != null) {
                onCategoryVodId(category.sourceId, category.siteKey, category.typeId, category.typeName)
                return@LaunchedEffect
            }
        }
        // 「继续观看」进来的是 EPISODE 行：海报/年份/简介/选集全都挂在剧集壳上，
        // 绑分集行整页几乎是空的。seriesKey 里已经带 sourceId + siteKey + vodId，
        // 查到的壳就是这条记录所属的那个数据源的整部剧，不存在跨源歧义，直接换绑、不用问。
        // 壳不在库里（换源重入库、老数据）时保持分集行渲染。
        if (m != null && m.kind == MediaKind.EPISODE) {
            val shell = vm.shellOf(m.seriesKey)
            if (shell != null) {
                resumeEpisode = m.takeIf { it.positionMs > 0 }
                id = shell.id
                m = shell
            }
        }
        media = m
        if (m != null) {
            // Emby 源：加载刮削信息（电影/剧集都支持）
            isEmbySource = vm.sourceOf(m.sourceId)?.kind == SourceKind.EMBY
            if (isEmbySource) {
                scraped = vm.embyDetailOf(m.sourceId, m.remoteId)
            }

            // 刮削结果一律问仓储层：它先读 scraped_meta 表，表里没有才轮到「联网刮削」开关
            // 和凭据决定要不要发请求。这里不能再自己拦一道开关 —— 拦了就把已经刮到、
            // 躺在表里的数据一起藏了，关着开关进详情页会退回源站那张豆瓣图。
            // id 传下去：拿到结果后回填 media 行并打上 scrapedAt
            tmdb = runCatching {
                vm.tmdbScrape(m.title, m.year, m.kind, id, m.genres)
            }.getOrNull()

            if (m.kind == MediaKind.SERIES) {
                val src = vm.sourceOf(m.sourceId)
                var eps = vm.episodesOf(m.seriesKey)

                if (src?.kind == SourceKind.TVBOX) {
                    var sources = vm.playSourcesOf(m.seriesKey)
                    playSources = sources
                    if (sources.isNotEmpty() && selectedPlaySource !in sources) selectedPlaySource = sources.first()
                    eps = if (sources.isNotEmpty()) vm.episodesBySource(m.seriesKey, selectedPlaySource)
                    else vm.episodesOf(m.seriesKey)
                    episodes = eps
                    selectedSeason = eps.firstOrNull()?.season ?: 1

                    vm.loadTvBoxDetail(m.sourceId, m.remoteId)
                    media = vm.mediaOf(id) ?: m
                    sources = vm.playSourcesOf(m.seriesKey)
                    playSources = sources
                    if (sources.isNotEmpty() && selectedPlaySource !in sources) selectedPlaySource = sources.first()
                    eps = if (sources.isNotEmpty()) vm.episodesBySource(m.seriesKey, selectedPlaySource)
                    else vm.episodesOf(m.seriesKey)
                } else if (src?.kind == SourceKind.EMBY) {
                    if (eps.isEmpty()) {
                        if (vm.loadEmbyEpisodes(m.sourceId, m.remoteId)) media = vm.mediaOf(id) ?: m
                    } else {
                        vm.ensureEmbyMediaInfoBackground(m.sourceId, m.remoteId, m.seriesKey)
                    }
                }

                episodes = eps
                selectedSeason = eps.firstOrNull()?.season ?: 1
            } else if (isEmbySource) {
                vm.ensureEmbyItemInfoBackground(m.sourceId, m.remoteId)
            }
        }
        loading = false
    }

    // 与 TV 端同口径：播放器「设片头」写的是壳行，而回前台这页不会重跑加载链，
    // 胶囊会停在进页时的旧值。回前台时把当前展示的这一行重读一次。
    LifecycleResumeEffect(media?.id) {
        val id = media?.id
        if (id != null) scope.launch { vm.mediaOf(id)?.let { media = it } }
        onPauseOrDispose { }
    }

    // 取色：用 Coil ImageLoader 直接解码海报 bitmap（比 AsyncImage.onSuccess 里取 drawable 更可靠）。
    // 手机端取色对象必须就是页面真正展示的那张图（posterArtUrl，会随全屏翻页/选图记忆变化）；
    // 旧实现固定拿 tmdb.posterUrl，翻到别的海报时背景色取的还是另一张图，而且翻页不重取。
    // 手机端从图上真实色块取色、不做饱和度硬拉，失败回落中性灰；电视端保留原逻辑不动。
    val context = LocalContext.current
    // 海报占屏比例：bgBrush 渐变起点必须对齐这个值，否则海报底部会和页面背景出现硬切。
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val headerRatio = if (isTv) 0.52f else 0.58f
    val headerH = screenH * headerRatio
    val boxAspect = LocalConfiguration.current.screenWidthDp.toFloat() /
        (LocalConfiguration.current.screenHeightDp * headerRatio).coerceAtLeast(1f)
    LaunchedEffect(posterArtUrl, media?.title, tmdb?.posterUrl, tmdb?.backdropUrl, boxAspect) {
        val m = media ?: return@LaunchedEffect
        val url = if (isTv) {
            val scrapedArt = tmdb?.posterUrl.orEmpty().ifBlank { tmdb?.backdropUrl.orEmpty() }
            scrapedArt.ifBlank { m.posterUrl.ifBlank { m.backdropUrl } }
        } else {
            posterArtUrl.trim()
        }
        if (url.isBlank()) {
            dominantColor = if (isTv) fallbackColorFromTitle(m.title) else AppColors.BrandBase
            return@LaunchedEffect
        }
        val toneKey = if (isTv) m.title else url
        val cached = FocusColorCache.get(url)
        if (cached != null) {
            dominantColor = cached
            Prefs.putDetailTone(toneKey, cached.toArgb())
            return@LaunchedEffect
        }
        val bmp = withContext(Dispatchers.Default) { loadPosterBitmap(context, url) }
        val color = bmp?.let { bmp ->
            runCatching {
                if (isTv) focusColorOf(bmp) else posterFocusColorOf(bmp, boxAspect)
            }.getOrNull()
        } ?: if (isTv) fallbackColorFromTitle(m.title) else AppColors.BrandBase
        FocusColorCache.put(url, color)
        // 一并写盘：下次冷启动进同一部片，第一帧就能拿到这个颜色（手机按海报 URL 做 key，换图不串色）
        Prefs.putDetailTone(toneKey, color.toArgb())
        dominantColor = color
    }

    val seasons = remember(episodes) { episodes.map { it.season }.distinct().sorted() }
    val visibleEpisodes = remember(episodes, selectedSeason) {
        if (seasons.size <= 1) episodes else episodes.filter { it.season == selectedSeason }
    }

    /**
     * 徽章取值：电影取该电影那个文件，剧集取当前季第一集那个文件。
     *
     * 剧集页上的当前条目是剧集壳，壳行没有画质字段 —— 直接用壳，徽章行会整行取空，
     * 画质徽章连同「共 N 集」一起消失。取值规则见 [badgeInfoFor]。
     */
    val badgeSource = if (media?.kind == MediaKind.SERIES) {
        visibleEpisodes.firstOrNull()
    } else media
    // 媒体流缓存是普通对象、不是 Compose 状态：后台补填好不会自动重组，订阅这个 tick
    vm.embyMediaInfoTick
    val badgeMediaInfo = badgeSource?.let { vm.embyMediaInfoOf(it.remoteId) }
    val badgeInfo = badgeInfoFor(
        isEmbySource = isEmbySource,
        item = media,
        badgeSource = badgeSource,
        scraped = scraped,
        mediaInfo = badgeMediaInfo
    )

    /**
     * 手机端分集分页：一部剧几十上百集时一次性铺出来，手机上要滑很久才够到最后一集。
     * 每页 20 集（两列 × 10 行），顶部给页码条直接跳。电视端不切分页，保持原来的整季铺开。
     */
    val episodePageSize = 20
    /** 剧集展示顺序：用源站返回的原始顺序（升序，与详情页 Grid / Emby 货架同口径） */
    val displayEpisodes = remember(visibleEpisodes) { visibleEpisodes }
    val episodePageCount = remember(displayEpisodes, episodePageSize) {
        if (displayEpisodes.isEmpty()) 0 else (displayEpisodes.size + episodePageSize - 1) / episodePageSize
    }
    var episodePage by remember(mediaId) { mutableStateOf(0) }
    // 换季 / 换播放源回到第一页：分集集合已经换了，还停在第 5 页会看到不相干的内容
    LaunchedEffect(selectedSeason, selectedPlaySource) { episodePage = 0 }
    // 集数变少（换了更短的季）时把越界的页码收回来
    LaunchedEffect(episodePageCount) {
        if (episodePage >= episodePageCount) episodePage = 0
    }
    val pagedEpisodes = remember(displayEpisodes, episodePage, episodePageSize) {
        if (isTv) displayEpisodes
        else displayEpisodes.drop(episodePage * episodePageSize).take(episodePageSize)
    }

    /**
     * 从封面图提取"聚焦色"，并把整页底色压成它的深色版本。
     *
     * 之前的实现只用了 Palette 的 darkMuted 并给很低的 alpha，暗色海报基本等于纯黑；
     * 这里改成：优先取有饱和度的色块 → 保证亮度/饱和度下限 → 整页用不透明深色铺满，
     * 所以无论海报明暗，页面都会带上它自己的色调。
     */
    // 海报占屏比例：bgBrush 渐变起点必须对齐这个值，否则海报底部会和页面背景出现硬切。
    val headerSpanPx = with(density) { headerH.toPx().roundToInt() }
    val posterScroll = remember(detailListState, headerSpanPx) {
        derivedStateOf {
            posterScrollProgress(
                detailListState.firstVisibleItemIndex,
                detailListState.firstVisibleItemScrollOffset,
                headerSpanPx
            )
        }
    }
    // 手机端跟随浅色/暗色模式：浅色把海报主色提亮成粉彩底 + 深色字，暗色保持原来的压暗版；电视端不参与
    val light = !isTv && AppColors.lightOn()
    val pageTones = remember(dominantColor, isTv, light) {
        if (dominantColor == Color.Unspecified) {
            // 兜底与当前模式同档：浅色给暖米白，暗色保持近黑，切模式不闪回暗底
            if (light) Color(0xFFF4F3EE) to Color(0xFFE7E6DF)
            else Color(0xFF080808) to Color(0xFF040404)
        } else if (isTv) {
            pageTonesOf(dominantColor)
        } else {
            phonePageTonesOf(dominantColor, light)
        }
    }
    val animatedTop by animateColorAsState(
        targetValue = pageTones.first,
        animationSpec = tween(Motion.SLOW),
        label = "page_top"
    )
    val animatedBottom by animateColorAsState(
        targetValue = pageTones.second,
        animationSpec = tween(Motion.SLOW),
        label = "page_bottom"
    )

    // 整页填充色：顶部 0~headerRatio 基本是主色，headerRatio 之后往深色渐变。
    // 关键：r 之后先保留一段纯 seamColor 缓冲带（r ~ r+0.06），再开始缓降。
    // 这样海报底部（headerScrim 已不透明）和页面背景有一段同色重叠区，
    // 哪怕有 1~2px 的渲染偏差，也落在纯色区内，肉眼绝对看不到交界线。
    val bgBrush = remember(animatedTop, animatedBottom, headerRatio) {
        val r = headerRatio
        val seam = lerp(animatedTop, animatedBottom, 0.08f)
        val early = r * 0.86f
        val earlyColor = lerp(animatedTop, animatedBottom, 0.04f)
        // 缓冲带终点：r 之后 6% 仍保持纯 seamColor
        val bufferEnd = r + (1f - r) * 0.06f
        val p1 = r + (1f - r) * 0.26f
        val p1Color = lerp(animatedTop, animatedBottom, 0.18f)
        val p2 = r + (1f - r) * 0.50f
        val p2Color = lerp(animatedTop, animatedBottom, 0.38f)
        val p3 = r + (1f - r) * 0.75f
        val p3Color = lerp(animatedTop, animatedBottom, 0.60f)
        Brush.verticalGradient(
            0f to animatedTop,
            early to earlyColor,
            r to seam,
            bufferEnd to seam,              // 缓冲带：与 headerScrim 底部重叠的纯色区
            p1 to p1Color,
            p2 to p2Color,
            p3 to p3Color,
            1f to animatedBottom
        )
    }

    // 封面 → 填充色的渐变过渡。
    // 关键：不透明度要一路缓降到 1f 才封顶，不能在 0.78 就压满 ——
    // 那样海报底部 22% 变成纯色块，标题看着像「海报截到影片名」，而不是浮在海报上。
    // 交界线仍然不会露：bgBrush 在 r~r+0.06 有一段纯 seamColor 缓冲带，
    // 和这条渐变终点（同为 seamColor）重叠，1~2px 的渲染偏差落在纯色区内。
    val headerScrim = remember(animatedTop, animatedBottom, light) {
        val seamColor = lerp(animatedTop, animatedBottom, 0.08f)
        if (light) {
            // 浅色：顶部轻压暗托住状态栏图标；中段起更快收到 seamColor 实色，
            // 让标题区的深色字落在纯浅底上——否则海报暗部会把字吃掉。
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.22f),
                0.22f to Color.Transparent,
                0.34f to seamColor.copy(alpha = 0.08f),
                0.46f to seamColor.copy(alpha = 0.30f),
                0.56f to seamColor.copy(alpha = 0.62f),
                0.64f to seamColor.copy(alpha = 0.90f),
                0.70f to seamColor,
                1f to seamColor
            )
        } else {
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.42f),
                0.26f to Color.Transparent,
                0.38f to seamColor.copy(alpha = 0.06f),
                0.50f to seamColor.copy(alpha = 0.18f),
                0.60f to seamColor.copy(alpha = 0.38f),
                0.72f to seamColor.copy(alpha = 0.60f),
                0.86f to seamColor.copy(alpha = 0.85f),
                1f to seamColor
            )
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(bgBrush)
            .onSizeChanged { detailRootHeightPx = it.height.toFloat() }
            .onGloballyPositioned { detailRootTopPx = it.positionInRoot().y }
    ) {
        // 底层 PosterLayer：固定半屏海报，位置不随信息层滚动；上滑缩小淡出，下拉放大进入全屏
        if (media != null) {
            val m = media!!
            // 底层海报跟随全屏 Pager 当前页：退出全屏后保留刚才看的那张
            val posterArt = posterArtUrl
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(headerH)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        val scrollProgress = posterScroll.value
                        val pullProgress = posterPull.coerceIn(0f, 1f)
                        val pullEased = pullProgress * pullProgress * (3f - 2f * pullProgress)
                        val scrollScale = posterDetailScale(scrollProgress)
                        val pullScale = 1f + 0.18f * pullEased
                        val scale = scrollScale * pullScale
                        scaleX = scale
                        scaleY = scale
                        alpha = posterDetailAlpha(scrollProgress)
                    }
            ) {
                if (posterArt.isNotBlank()) {
                    AsyncImage(
                        model = posterArt,
                        contentDescription = m.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(Modifier.fillMaxSize().background(animatedTop))
                }
                Box(Modifier.fillMaxSize().background(headerScrim))
            }
        }

        // 全屏海报层：叠在固定海报之上，退出时随进度淡出露出下层海报
        if (posterFullscreen && media != null && fullscreenPosters.isNotEmpty()) {
            val current = media!!
            PosterFullscreenLayer(
                posters = fullscreenPosters,
                pagerState = posterPagerState,
                pagerAlpha = {
                    val p = if (posterDragging) posterDragProgress else posterExitProgress.value
                    1f - p.coerceIn(0f, 1f)
                },
                title = current.title,
                kindLabel = if (current.kind == MediaKind.SERIES) "剧集" else "电影",
                year = current.year,
                genres = current.genres.ifBlank { tmdb?.genres.orEmpty() },
                rating = if (current.rating > 0) current.rating else tmdb?.rating ?: 0.0,
                overview = current.overview.ifBlank { tmdb?.overview.orEmpty() },
                showHint = showPosterGestureHint,
                onBack = { exitPosterFullscreen() },
                onDragStart = {
                    showPosterGestureHint = false
                    posterDragging = true
                    posterDragProgress = posterExitProgress.value.coerceIn(0f, 1f)
                },
                onDragProgress = { fraction ->
                    if (posterDragging) posterDragProgress = fraction
                },
                onDragEnd = { velocityY ->
                    val complete = posterDragProgress >= POSTER_EXIT_DRAG_THRESHOLD ||
                        -velocityY >= exitFlingVelocityPx
                    settlePosterExitDrag(complete, velocityY)
                },
                onDragCancel = { settlePosterExitDrag(false) }
            )
        }

        // 上层 InfoLayer：全页唯一滚动容器，进入/退出时只有它做 translationY；背景透明以露出底层海报
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val progress = (if (posterDragging) posterDragProgress else posterExitProgress.value)
                        .coerceIn(0f, 1f)
                    translationY = size.height * (1f - progress) + posterPull * pullTargetPx
                }
        ) {
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppColors.Brand)
            }
        } else if (media == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("条目不存在", color = PageTextSecondary)
            }
        } else {
            val item = media!!
            // 合并 Emby / TMDB 刮削结果。
            // 图（海报/背景/Logo）：一律刮来的优先，源站那张常常是豆瓣缩略图；
            // 文本（简介/评分）：仍然条目优先，源站给的简介跟这条播放数据是配套的。
            val effectiveLogo = tmdb?.logoUrl.orEmpty().ifBlank { item.logoUrl }
            val effectiveOverview = item.overview.ifBlank { tmdb?.overview.orEmpty() }
            val effectiveRating = if (item.rating > 0) item.rating else tmdb?.rating ?: 0.0

            // 主演名单：Emby 刮削优先、TMDB 补齐，最后回落到源自己给的 actors；
            // 源给的名单没有头像，走 CastCard 的首字占位样式
            val castList = ((if (manualTmdb) null else scraped?.actors)?.map { it.toCast() }
                ?: tmdb?.actors?.map { it.toCast() }.orEmpty()
                    .takeIf { it.isNotEmpty() }
                ?: splitCastNames(item.actors).take(12).map { CastPerson(it, "", "") })

            // 简介折叠态。溢出与否读真实排版结果（hasVisualOverflow），不用字数当代理：
            // 同样长度的简介在不同字号/屏宽下行数差很多，按字数判断会漏展开入口或凭空多一个。
            var descExpanded by remember(mediaId) { mutableStateOf(false) }
            var descOverflow by remember(mediaId, effectiveOverview) { mutableStateOf(false) }

            // 信息层直接叠在固定海报上，列表内容可读性由文字阴影与背景渐变保证

            LazyColumn(
                state = detailListState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(posterPullConnection),
                contentPadding = PaddingValues(bottom = 32.dp + GlassBarClearance)
            ) {
                // ---------- 顶部海报：海报本体在底层固定 PosterLayer，这里只放标题覆盖 ----------
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(headerH)
                    ) {
                        // 标题覆盖层：水平居中、贴海报下沿（距底 16dp）
                        Column(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp)
                                .padding(bottom = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            // 标题：优先用刮削到的 Logo 图，文字次之
                            // 记录静止时标题底边的位置，用于换算“名字下滑到屏高 75%”的下拉距离
                            Box(
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    if (!posterFullscreen && posterPull == 0f &&
                                        detailListState.firstVisibleItemIndex == 0 &&
                                        detailListState.firstVisibleItemScrollOffset == 0
                                    ) {
                                        val pos = coords.positionInRoot()
                                        nameBottomInRootPx = pos.y + coords.size.height
                                    }
                                }
                            ) {
                                if (effectiveLogo.isNotBlank()) {
                                    AsyncImage(
                                        model = effectiveLogo,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .height(80.dp)
                                            .widthIn(max = 360.dp)
                                    )
                                } else {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = if (light) AppColors.TextPrimary else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }

                            // 类型字段（电影 / 剧集，剧集额外带集数）+ 年份/评分
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TypeChip(if (item.kind == MediaKind.SERIES) "剧集" else "电影")
                                if (item.kind == MediaKind.SERIES && visibleEpisodes.isNotEmpty()) {
                                    TypeChip("共 ${visibleEpisodes.size} 集")
                                }
                                val meta = detailMeta(item, effectiveRating)
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (light) AppColors.TextSecondary else Color.White.copy(alpha = 0.80f)
                                    )
                                }
                            }

                            // 第三行：格式徽章（TMDB 图标 + 画质）
                            // Emby 走刮削得到的 MediaSources；TVBox 协议没有这些字段，
                            // 用详情页入库时的文件名推测值，播过一次后由 Media3 真实轨道覆盖。
                            // 有数据才显示，什么都没有就自然留出空行不占位
                            FormatBadgesRow(
                                tmdbEnabled = tmdb != null,
                                resolution = badgeInfo.resolution,
                                hdr = badgeInfo.hdr,
                                codec = badgeInfo.codec,
                                audio = badgeInfo.audio,
                                light = light
                            )
                        }
                    }
                }

                // ---------- 播放按钮 + 分辨率 + 文件大小 ----------
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .padding(top = 4.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // resumeEpisode 只在「继续观看」进来改绑到剧集壳之后有值：壳自己没有可播地址，
                        // 播放目标要落回用户真正在看的那一集（它可能属于另一条云盘，visibleEpisodes 未必含它）
                        val target = resumeEpisode ?: playTarget(item, visibleEpisodes)
                        // 主按钮：品牌渐变实底压黑字
                        AppButton(
                            text = if (item.kind == MediaKind.SERIES) {
                                val ep = resumeEpisode
                                    ?: visibleEpisodes.firstOrNull { it.positionMs > 0 }
                                    ?: visibleEpisodes.firstOrNull()
                                ep?.let { "继续观看  ${it.title}" } ?: "开始播放"
                            } else "播放",
                            onClick = { if (target != null) onPlay(target.id) },
                            enabled = target != null,
                            variant = AppButtonVariant.Primary,
                            icon = Icons.Filled.PlayArrow,
                            iconSize = 20.dp,
                            // 与右侧收藏按钮同高（48dp）：主按钮默认只有 40dp，
                            // 两颗并排时一高一低，看着像没对齐
                            minHeight = 48.dp,
                            modifier = Modifier.weight(0.72f)
                        )

                        // 右侧：仅文件大小
                        val size = scraped?.fileSizeBytes?.takeIf { it > 0 }
                        if (size != null) {
                            Text(
                                text = PlayerFactory.formatBytes(size),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (light) AppColors.TextTertiary else Color.White.copy(alpha = 0.68f),
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(0.28f)
                            )
                        }

                        val fav = item.favorite
                        IconButton(
                            onClick = {
                                val next = !fav
                                vm.toggleFavorite(item.id, next)
                                media = media?.copy(favorite = next)
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(Radius.Md)
                                // 已收藏态保留红色选中描边，不被材质档位覆盖（只给未收藏态接玻璃）
                                .then(
                                    if (fav) {
                                        Modifier
                                            .background(Brush.verticalGradient(DetailGlassStops))
                                            .border(1.dp, SolidColor(ButtonMaterial.FavoriteRed.copy(alpha = 0.58f)), Radius.Md)
                                    } else {
                                        Modifier.phoneGlass(
                                            Radius.Md,
                                            Modifier.background(Brush.verticalGradient(DetailGlassStops))
                                                .border(1.dp, DetailGlassEdge, Radius.Md)
                                        )
                                    }
                                )
                        ) {
                            Icon(
                                if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = if (fav) "取消收藏" else "收藏",
                                tint = if (fav) ButtonMaterial.FavoriteRed
                                else if (light) AppColors.TextPrimary else Color.White
                            )
                        }

                        // 全屏海报入口：与收藏按钮同款 48dp 玻璃图标按钮
                        IconButton(
                            onClick = { enterPosterFullscreen() },
                            enabled = fullscreenPosters.isNotEmpty(),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(Radius.Md)
                                .phoneGlass(Radius.Md, Modifier.background(Brush.verticalGradient(DetailGlassStops))
                                .border(1.dp, DetailGlassEdge, Radius.Md))
                        ) {
                            Icon(
                                Icons.Filled.Fullscreen,
                                contentDescription = "全屏海报",
                                tint = (if (light) AppColors.TextPrimary else Color.White)
                                    .copy(alpha = if (fullscreenPosters.isNotEmpty()) 1f else 0.4f)
                            )
                        }
                    }
                }

                // ---------- 简介 ----------
                if (effectiveOverview.isNotBlank()) {
                    item {
                        Column(Modifier.padding(horizontal = 18.dp)) {
                            Text(
                                "简介",
                                style = MaterialTheme.typography.titleMedium,
                                color = PageTextPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                effectiveOverview,
                                style = MaterialTheme.typography.bodyLarge,
                                color = PageTextSecondary,
                                maxLines = if (descExpanded) Int.MAX_VALUE else 4,
                                overflow = if (descExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                                onTextLayout = { layout ->
                                    if (!descExpanded) descOverflow = layout.hasVisualOverflow
                                }
                            )
                            if (descExpanded || descOverflow) {
                                Box(
                                    Modifier
                                        .heightIn(min = 44.dp)
                                        .clip(Radius.Sm)
                                        .clickable { descExpanded = !descExpanded },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        if (descExpanded) "收起" else "展开更多",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AppColors.BrandInk,
                                        modifier = Modifier.padding(horizontal = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // ---------- 刮削信息（标语/分级/工作室/导演）：Emby 优先，TMDB 补齐 ----------
                run {
                    val tagline = if (manualTmdb) {
                        tmdb?.tagline.orEmpty()
                    } else {
                        scraped?.tagline.orEmpty().ifBlank { tmdb?.tagline.orEmpty() }
                    }
                    val chips = buildList {
                        scraped?.let {
                            if (it.officialRating.isNotBlank()) add(it.officialRating)
                            addAll(it.studios.take(2))
                        }
                    }
                    val directors = ((if (manualTmdb) null else scraped?.directors)?.map { it.toCast() }
                        ?: tmdb?.directors?.map { it.toCast() }.orEmpty()
                            .takeIf { it.isNotEmpty() }
                        ?: splitCastNames(item.directors).take(3).map { CastPerson(it, "", "") })

                    if (tagline.isNotBlank() || chips.isNotEmpty() || directors.isNotEmpty()) {
                        item {
                            Column(
                                Modifier
                                    .padding(horizontal = 18.dp)
                                    .padding(top = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (tagline.isNotBlank()) {
                                    Text(
                                        "“$tagline”",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PageTextSecondary,
                                        fontStyle = FontStyle.Italic
                                    )
                                }

                                if (chips.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        chips.forEach { label ->
                                            Box(
                                                Modifier
                                                    .clip(Radius.Sm)
                                                    .background(PageSurfaceHi)
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PageTextSecondary
                                                )
                                            }
                                        }
                                    }
                                }

                                if (directors.isNotEmpty()) {
                                    Text(
                                        "导演  " + directors.joinToString("  ") { it.name },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = PageTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                // ---------- 季切换 ----------
                if (seasons.size > 1) {
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(seasons) { s ->
                                val glass = LocalEffect.current != PhoneEffect.CLASSIC
                                val selected = selectedSeason == s
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedSeason = s },
                                    label = { Text("第 $s 季") },
                                    shape = DetailChipShape,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AppColors.Brand,
                                        selectedLabelColor = AppColors.OnBrand,
                                        containerColor = if (glass) glassChipContainer()
                                        else if (light) AppColors.SurfaceHi else Color.White.copy(alpha = 0.10f),
                                        labelColor = PageTextSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = if (glass) glassChipBorder()
                                        else if (light) Color.Black.copy(alpha = 0.12f)
                                        else Color.White.copy(alpha = 0.28f),
                                        selectedBorderColor = Color.Transparent
                                    )
                                )
                            }
                        }
                    }
                }

                // ---------- 分集 ----------
                if (item.kind == MediaKind.SERIES) {
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp)
                                .padding(top = 14.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "剧集",
                                style = MaterialTheme.typography.titleLarge,
                                color = PageTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${visibleEpisodes.size} 集",
                                style = MaterialTheme.typography.labelSmall,
                                color = PageTextTertiary
                            )
                            // 「跳过片头」胶囊：剧集 + 全局开关开启才出现，点击弹预设面板。
                            // 配置写在剧集壳行上：全剧生效、每部剧只配一次。
                            if (Prefs.skipIntroEnabled && item.seriesKey.isNotBlank()) {
                                val introMs = item.introSkipMs
                                val brand = AppColors.Brand
                                val brandInk = AppColors.BrandInk
                                val introConfigured = introMs > 0
                                Text(
                                    text = if (introConfigured) "跳过片头 ${fmtIntroMs(introMs)}"
                                    else "跳过片头",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (introConfigured) brandInk else PageTextSecondary,
                                    modifier = Modifier
                                        .padding(start = 10.dp)
                                        .clip(Radius.Pill)
                                        .then(
                                            if (introConfigured) {
                                                // 已配置态是「选中」语义，固定品牌色胶囊，不接材质档位覆盖
                                                Modifier
                                                    .background(
                                                        Brush.verticalGradient(
                                                            listOf(brand.copy(alpha = 0.28f), brand.copy(alpha = 0.14f))
                                                        )
                                                    )
                                                    .border(
                                                        1.dp,
                                                        Brush.verticalGradient(
                                                            listOf(brand.copy(alpha = 0.70f), brand.copy(alpha = 0.35f))
                                                        ),
                                                        Radius.Pill
                                                    )
                                            } else {
                                                Modifier.phoneGlass(
                                                    Radius.Pill,
                                                    Modifier
                                                        .background(Brush.verticalGradient(DetailGlassStops))
                                                        .border(1.dp, DetailGlassEdge, Radius.Pill)
                                                )
                                            }
                                        )
                                        .clickable { showSkipSheet = true }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // ---------- 播放源 / 云盘切换 ----------
                    // 同一部剧有多条云盘时，展示为横向可选 chips；默认第一条，点击切换该源的分集。
                    if (playSources.size > 1) {
                        item {
                            // 切换线路后把当前选中的 chip 滚进可见区域（放在 item 内：行已组合时才滚动）
                            LaunchedEffect(selectedPlaySource, playSources) {
                                val idx = playSources.indexOf(selectedPlaySource)
                                if (idx > 0) playSourceListState.animateScrollToItem(idx)
                            }
                            LazyRow(
                                state = playSourceListState,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(playSources) { src ->
                                    val glass = LocalEffect.current != PhoneEffect.CLASSIC
                                    val selected = selectedPlaySource == src
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            // 换源前记住「用户要看的是哪一集」：旧分集行继续挂在
                                            // resumeEpisode 上的话，换了网盘再按「继续观看」会播回上一条源。
                                            val anchor = resumeEpisode
                                                ?: playTarget(item, visibleEpisodes)
                                                    ?.takeIf { it.kind == MediaKind.EPISODE }
                                            selectedPlaySource = src
                                            scope.launch {
                                                val next = vm.episodesBySource(item.seriesKey, src)
                                                val same = matchEpisodeInSource(anchor, next)
                                                episodes = next
                                                selectedSeason = when {
                                                    same != null -> same.season
                                                    next.isNotEmpty() -> next.first().season
                                                    else -> 1
                                                }
                                                // 续播锚点只在「这页本来就是靠它开的」时跟着换源，
                                                // 没锚点的正常进入不改主按钮语义
                                                if (resumeEpisode != null) resumeEpisode = same
                                            }
                                        },
                                        label = { Text(src, maxLines = 1) },
                                        shape = DetailChipShape,
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = AppColors.Brand,
                                            selectedLabelColor = AppColors.OnBrand,
                                            containerColor = if (glass) glassChipContainer()
                                            else if (light) AppColors.SurfaceHi else Color.White.copy(alpha = 0.10f),
                                            labelColor = PageTextSecondary
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = selected,
                                            borderColor = if (glass) glassChipBorder()
                                            else if (light) Color.Black.copy(alpha = 0.12f)
                                            else Color.White.copy(alpha = 0.28f),
                                            selectedBorderColor = Color.Transparent
                                        )
                                    )
                                }
                            }
                        }
                    }

                    if (visibleEpisodes.isEmpty()) {
                        item {
                            Text(
                                "暂无分集，可能是来源接口未返回播放地址",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PageTextTertiary,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                            )
                        }
                    } else {
                        // ---------- 分页条（仅手机端） ----------
                        // 分页条可横滑（页数多被遮挡时滑动即可）。
                        if (!isTv && episodePageCount > 1) {
                            item {
                                LazyRow(
                                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(episodePageCount) { p ->
                                        val from = p * episodePageSize + 1
                                        val to = minOf((p + 1) * episodePageSize, visibleEpisodes.size)
                                        val glass = LocalEffect.current != PhoneEffect.CLASSIC
                                        val selected = episodePage == p
                                        FilterChip(
                                            selected = selected,
                                            onClick = { episodePage = p },
                                            label = { Text("$from-$to") },
                                            shape = DetailChipShape,
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = AppColors.Brand,
                                                selectedLabelColor = AppColors.OnBrand,
                                                containerColor = if (glass) glassChipContainer() else PageSurfaceHi,
                                                labelColor = PageTextSecondary
                                            ),
                                            border = if (glass) {
                                                FilterChipDefaults.filterChipBorder(
                                                    enabled = true,
                                                    selected = selected,
                                                    borderColor = glassChipBorder(),
                                                    selectedBorderColor = Color.Transparent
                                                )
                                            } else {
                                                FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (isEmbySource) {
                            // Emby：横向剧照货架，手指左右滑动浏览；分页条仍在上方跳页。
                            item {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth().height(90.dp),
                                    contentPadding = PaddingValues(horizontal = 18.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    itemsIndexed(pagedEpisodes, key = { _, ep -> ep.id }) { _, ep ->
                                        EpisodeCard(
                                            episode = ep,
                                            isEmby = true,
                                            modifier = Modifier.width(160.dp),
                                            onClick = { onPlay(ep.id) }
                                        )
                                    }
                                }
                            }
                        } else {
                        itemsIndexed(
                            pagedEpisodes.chunked(if (isTv) 4 else 2),
                            // key 带位置 + 行首集 id：切线路/翻页时同一位置换了数据就换 key，
                            // 没换的行不重新组合，选集卡不用重画
                            key = { index, row -> "ep_row_${index}_${row.first().id}" },
                            contentType = { _, _ -> "ep_row" }
                        ) { _, row ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                row.forEach { ep ->
                                    Box(Modifier.weight(1f)) {
                                        EpisodeCard(
                                            episode = ep,
                                            isEmby = isEmbySource,
                                            onClick = { onPlay(ep.id) }
                                        )
                                    }
                                }
                                repeat((if (isTv) 4 else 2) - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        }
                    }
                }

                // ---------- 主演：排在剧集之后 ----------
                // 原来夹在简介与选集之间，滚到选集前总要先路过一排头像；
                // 挪到选集下面，进详情先看到剧情与选集，主演放在末尾。
                if (castList.isNotEmpty()) {
                    item {
                        Column(
                            Modifier
                                .padding(horizontal = 18.dp)
                                .padding(top = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "主演",
                                style = MaterialTheme.typography.titleMedium,
                                color = PageTextPrimary
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(top = 4.dp)
                            ) {
                                items(castList, key = { it.name + it.role }) { person ->
                                    CastCard(person)
                                }
                            }
                        }
                    }
                }
            }

            // ---------- 「跳过片头」预设面板 ----------
            if (showSkipSheet && item.kind == MediaKind.SERIES && item.seriesKey.isNotBlank()) {
                SkipIntroSheet(
                    currentMs = item.introSkipMs,
                    onDismiss = { showSkipSheet = false },
                    onPick = { ms ->
                        showSkipSheet = false
                        scope.launch {
                            // 写成功后重读壳行，胶囊文案立刻反映新值
                            if (vm.setIntroSkip(item.seriesKey, ms)) {
                                media = vm.mediaOf(item.id) ?: media
                            }
                        }
                    }
                )
            }
        }

        media?.let { current ->
            if (showScrapeSheet) {
                ManualScrapeSheet(
                    initialTitle = ScrapeTitle.forSearch(current.title),
                    initialYear = current.year,
                    initialKind = when {
                        current.kind == MediaKind.MOVIE -> MediaKind.MOVIE
                        ScrapeCategory.ofSource(current.genres) == ScrapeCategory.ANIME -> "ANIME"
                        else -> MediaKind.SERIES
                    },
                    submitting = scrapeSubmitting,
                    error = scrapeError,
                    onDismiss = { if (!scrapeSubmitting) showScrapeSheet = false },
                    onSubmit = { inputTitle, inputYear, inputKind ->
                        val cleanTitle = inputTitle.trim()
                        val yearText = inputYear.trim()
                        if (cleanTitle.isBlank() ||
                            (yearText.isNotEmpty() && (yearText.length != 4 || !yearText.all { it.isDigit() }))
                        ) {
                            scrapeError = "请输入片名和 4 位年份（年份可留空）"
                        } else {
                            scrapeError = ""
                            scrapeSubmitting = true
                            scope.launch {
                                try {
                                    val kind = if (inputKind == "ANIME") MediaKind.SERIES else inputKind
                                    val category = if (inputKind == "ANIME") {
                                        ScrapeCategory.ANIME
                                    } else {
                                        ScrapeCategory.LIVE
                                    }
                                    val result = runCatching {
                                        vm.tmdbScrapeManual(
                                            title = cleanTitle,
                                            year = yearText.toIntOrNull() ?: 0,
                                            kind = kind,
                                            mediaId = current.id,
                                            genres = current.genres,
                                            categoryOverride = category
                                        )
                                    }.getOrNull()
                                    if (result == null) {
                                        scrapeError = "刮削失败，请检查片名、年份、类型或 TMDB 凭据"
                                    } else {
                                        tmdb = result
                                        manualTmdb = true
                                        media = vm.mediaOf(current.id) ?: current.copy(
                                            overview = result.overview.ifBlank { current.overview },
                                            rating = result.rating.takeIf { it > 0 } ?: current.rating,
                                            posterUrl = result.posterUrl.ifBlank { current.posterUrl },
                                            backdropUrl = result.backdropUrl.ifBlank { current.backdropUrl },
                                            logoUrl = result.logoUrl.ifBlank { current.logoUrl },
                                            genres = result.genres.ifBlank { current.genres }
                                        )
                                        showScrapeSheet = false
                                    }
                                } finally {
                                    scrapeSubmitting = false
                                }
                            }
                        }
                    }
                )
            }
        }
        }

        // 右上角三点：不随上层内容滚动/下拉/进出全屏位移，显隐与底部导航栏同步
        AnimatedVisibility(
            visible = !posterFullscreen && !loading && media != null,
            enter = fadeIn(tween(Motion.BASE)),
            exit = fadeOut(tween(Motion.FAST)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 11.dp, end = 6.dp)
        ) {
            Box {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(Radius.Md)
                        .clickable {
                            scrapeError = ""
                            showMoreMenu = true
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .width(28.dp)
                            .height(34.dp)
                            .clip(Radius.Md)
                            // 浮在海报上的控件不跟颜色模式翻面：同首页 Hero 顶栏口径，恒暗玻璃 + 白图标，
                            // 否则浅色模式下深色图标落到深色海报上就读不出来
                            .phoneGlass(Radius.Md, Modifier.background(Brush.verticalGradient(DetailGlassStops))
                            .border(1.dp, DetailGlassEdge, Radius.Md), dark = true),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "更多",
                            modifier = Modifier.size(20.dp),
                            tint = Color.White
                        )
                    }
                }
                DropdownMenu(
                    expanded = showMoreMenu,
                    onDismissRequest = { showMoreMenu = false },
                    modifier = if (LocalEffect.current == PhoneEffect.CLASSIC) Modifier
                    else Modifier.phoneGlass(Radius.Md, dense = true),
                    containerColor = if (LocalEffect.current == PhoneEffect.CLASSIC) AppColors.SurfaceHi
                    else Color.Transparent
                ) {
                    DropdownMenuItem(
                        text = { Text("刮削", color = AppColors.TextPrimary) },
                        onClick = {
                            showMoreMenu = false
                            scrapeError = ""
                            showScrapeSheet = true
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualScrapeSheet(
    initialTitle: String,
    initialYear: Int,
    initialKind: String,
    submitting: Boolean,
    error: String,
    onDismiss: () -> Unit,
    onSubmit: (String, String, String) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var year by remember { mutableStateOf(initialYear.takeIf { it > 0 }?.toString().orEmpty()) }
    var kind by remember { mutableStateOf(initialKind) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = AppColors.TextPrimary,
        unfocusedTextColor = AppColors.TextPrimary,
        focusedBorderColor = AppColors.Brand,
        unfocusedBorderColor = AppColors.SurfaceHi
    )

    // 玻璃底画在内容根节点上：不能挂 ModalBottomSheet 的 modifier，那一层在
    // draggableAnchors 偏移节点外侧，背景会被留在屏幕顶部、内容却在底部。
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        shape = DetailSheetShape,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .phoneGlass(DetailSheetShape, Modifier.background(AppColors.Surface, DetailSheetShape), dense = true)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
            Text(
                "手动刮削",
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary
            )
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !submitting,
                singleLine = true,
                label = { Text("片名") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                colors = fieldColors
            )
            OutlinedTextField(
                value = year,
                onValueChange = { year = it.filter(Char::isDigit).take(4) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !submitting,
                singleLine = true,
                label = { Text("年份（可留空）") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                colors = fieldColors
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                listOf(
                    MediaKind.MOVIE to "电影",
                    MediaKind.SERIES to "电视剧",
                    "ANIME" to "动漫"
                ).forEach { (value, label) ->
                    val glass = LocalEffect.current != PhoneEffect.CLASSIC
                    val selected = kind == value
                    FilterChip(
                        selected = selected,
                        onClick = { if (!submitting) kind = value },
                        enabled = !submitting,
                        label = { Text(label) },
                        shape = DetailChipShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppColors.Brand,
                            selectedLabelColor = AppColors.OnBrand,
                            containerColor = if (glass) glassChipContainer() else AppColors.SurfaceHi,
                            labelColor = AppColors.TextSecondary
                        ),
                        border = if (glass) {
                            FilterChipDefaults.filterChipBorder(
                                enabled = !submitting,
                                selected = selected,
                                borderColor = glassChipBorder(),
                                selectedBorderColor = Color.Transparent
                            )
                        } else {
                            FilterChipDefaults.filterChipBorder(enabled = !submitting, selected = selected)
                        }
                    )
                }
            }
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            AppButton(
                text = if (submitting) "刮削中…" else "开始刮削",
                onClick = { onSubmit(title, year, kind) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !submitting
            )
        }
    }
}

/**
 * 「跳过片头」底部面板：预设档位 chips + 自定义 mm:ss 输入。
 * 选中即写入剧集壳行（全剧生效），0 表示清除（不跳）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SkipIntroSheet(currentMs: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val presets = listOf(0L to "不跳", 30_000L to "30s", 60_000L to "60s", 90_000L to "90s",
        120_000L to "120s", 150_000L to "150s")
    var custom by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        shape = DetailSheetShape,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .phoneGlass(DetailSheetShape, Modifier.background(AppColors.Surface, DetailSheetShape), dense = true)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
            Text(
                "跳过片头（全剧生效，只需配置一次）",
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { (ms, label) ->
                    val glass = LocalEffect.current != PhoneEffect.CLASSIC
                    val selected = currentMs == ms
                    FilterChip(
                        selected = selected,
                        onClick = { onPick(ms) },
                        label = { Text(label) },
                        shape = DetailChipShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppColors.Brand,
                            selectedLabelColor = AppColors.OnBrand,
                            containerColor = if (glass) glassChipContainer() else AppColors.SurfaceHi,
                            labelColor = AppColors.TextSecondary
                        ),
                        border = if (glass) {
                            FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = glassChipBorder(),
                                selectedBorderColor = Color.Transparent
                            )
                        } else {
                            FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
                        }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("自定义 分:秒，如 1:30") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = AppColors.TextPrimary,
                        unfocusedTextColor = AppColors.TextPrimary,
                        focusedBorderColor = AppColors.Brand,
                        unfocusedBorderColor = AppColors.SurfaceHi
                    )
                )
                AppButton(
                    text = "确定",
                    variant = AppButtonVariant.Primary,
                    onClick = {
                        parseIntroInput(custom)?.let { onPick(it) }
                    }
                )
            }
        }
    }
}

/** 解析 mm:ss / h:mm:ss / 纯秒数输入，非法返回 null；上限 30 分钟 */
internal fun parseIntroInput(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val sec = if (text.contains(':')) {
        val parts = text.split(':')
        if (parts.size > 3 || parts.any { it.isBlank() || !it.all { c -> c.isDigit() } }) return null
        val nums = parts.map { it.toLong() }
        when (nums.size) {
            1 -> nums[0]
            2 -> nums[0] * 60 + nums[1]
            else -> nums[0] * 3600 + nums[1] * 60 + nums[2]
        }
    } else {
        if (!text.all { it.isDigit() }) return null
        text.toLong()
    }
    if (sec <= 0 || sec > 1800) return null
    return sec * 1000L
}

/** 决定「播放」按钮跳哪一集：优先未看完的，其次第一集 */
private fun playTarget(item: MediaEntity, episodes: List<MediaEntity>): MediaEntity? =
    if (item.kind == MediaKind.SERIES) {
        episodes.firstOrNull { it.positionMs > 0 } ?: episodes.firstOrNull()
    } else item

/** 统一演职员展示类型，抹平 EmbyClient.Person / TmdbClient.Person 的差异 */
private data class CastPerson(val name: String, val role: String, val imageUrl: String)

private fun EmbyClient.Person.toCast() = CastPerson(name, role, imageUrl)
private fun com.chen.doudoutv.data.tmdb.TmdbClient.Person.toCast() = CastPerson(name, role, imageUrl)

/**
 * 年份 + 评分行。
 * 注意这里不再输出「剧集」二字——标题区已经用 TypeChip 单独标了类型，
 * 两处都写会出现「剧集 · 剧集」的重复。
 */
private fun detailMeta(item: MediaEntity, rating: Double = item.rating): String {
    val parts = mutableListOf<String>()
    if (item.year > 0) parts += item.year.toString()
    if (rating > 0) parts += "★ %.1f".format(rating)
    return parts.joinToString("  ·  ")
}

/** 类型胶囊标签：电影 / 剧集 / 集数，半透明底叠在海报上仍清晰（浅色模式翻成淡黑底 + 深色字） */
@Composable
private fun TypeChip(label: String) {
    val light = AppColors.lightOn()
    Box(
        Modifier
            .clip(Radius.Pill)
            .phoneGlass(
                Radius.Pill,
                Modifier.background(if (light) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.20f)),
                dark = !light
            )
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (light) AppColors.TextPrimary else Color.White,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 演员卡：圆形头像 + 姓名 + 角色 */
@Composable
private fun CastCard(person: CastPerson) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(64.dp)
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(PageSurfaceHi),
            contentAlignment = Alignment.Center
        ) {
            if (person.imageUrl.isNotBlank()) {
                AsyncImage(
                    model = person.imageUrl,
                    contentDescription = person.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    person.name.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    color = PageTextSecondary
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            person.name,
            style = MaterialTheme.typography.labelSmall,
            color = PageTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (person.role.isNotBlank()) {
            Text(
                person.role,
                style = MaterialTheme.typography.labelSmall,
                color = PageTextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EpisodeCard(
    episode: MediaEntity,
    isEmby: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val shape = Radius.Md
    val playing = episode.positionMs > 0

    // Emby 来源：16:9 剧照缩略图卡（剧照入库时已写进 posterUrl）。
    // TVBox 没有剧照，仍走下面的文字行，样式一字不动。
    if (isEmby) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .phoneGlass(shape, Modifier.background(Brush.verticalGradient(DetailGlassStops))
                .border(1.dp, DetailGlassEdge, shape), dense = true)
                .then(if (focused) Modifier.border(2.dp, AppColors.Brand, shape) else Modifier)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .focusable()
        ) {
            EpisodeStill(episode)
        }
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .phoneGlass(shape, Modifier.background(Brush.verticalGradient(DetailGlassStops))
            .border(1.dp, DetailGlassEdge, shape), dense = true)
            .then(if (focused) Modifier.border(2.dp, AppColors.Brand, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable()
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = if (episode.episode > 0) "E%02d".format(episode.episode) else "•",
            style = MaterialTheme.typography.labelMedium,
            color = if (playing) AppColors.BrandInk else PageTextTertiary
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyMedium,
                color = PageTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (playing && episode.durationMs > 0) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .clip(Radius.Pill)
                        .background(
                            if (AppColors.lightOn()) Color.Black.copy(alpha = 0.12f)
                            else Color.White.copy(alpha = 0.2f)
                        )
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(
                                (episode.positionMs.toFloat() / episode.durationMs.toFloat())
                                    .coerceIn(0f, 1f)
                            )
                            .height(2.5.dp)
                            .background(AppColors.Brand)
                    )
                }
            }
        }
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = PageTextTertiary,
            modifier = Modifier.size(18.dp)
        )
    }
}

/** 标题（名字）下滑到屏高 75% 对应的下拉进度，松手即进入全屏海报 */
private const val POSTER_PULL_ENTER_THRESHOLD = 0.98f
/** 退出全屏时底部上滑超过屏高 8% 松手（或上滑速度足够快）即回到详情页 */
private const val POSTER_EXIT_DRAG_THRESHOLD = 0.08f

/** 详情层 scrollTop -> 0..1 滚动进度：滚过海报高度即满进度 */
internal fun posterScrollProgress(firstIndex: Int, firstOffsetPx: Int, spanPx: Int): Float {
    if (spanPx <= 0) return 0f
    if (firstIndex > 0) return 1f
    if (firstIndex < 0) return 0f
    return (firstOffsetPx.toFloat() / spanPx.toFloat()).coerceIn(0f, 1f)
}

/** 滚动进度映射到海报缩放：1f = 初始尺寸，随进度平滑缩小 */
internal fun posterDetailScale(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    val eased = p * p * (3f - 2f * p)
    return 1f - 0.38f * eased
}

/** 滚动进度映射到海报透明度：滚过海报高度完全消失 */
internal fun posterDetailAlpha(progress: Float): Float =
    1f - progress.coerceIn(0f, 1f)

/**
 * 全屏海报列表：优先 TMDB 多海报；旧数据没有多图时依次回落到
 * TMDB 主海报 / 条目海报 / 条目背景图，保证至少有一张可展示。
 */
internal fun buildFullscreenPosters(
    tmdb: com.chen.doudoutv.data.tmdb.TmdbClient.ScrapeResult?,
    item: MediaEntity?
): List<String> {
    val multi = tmdb?.posterUrls.orEmpty()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
    if (multi.isNotEmpty()) return multi
    val fallback = listOfNotNull(tmdb?.posterUrl, item?.posterUrl, item?.backdropUrl)
        .map { it.trim() }
        .firstOrNull { it.isNotBlank() }
    return listOfNotNull(fallback)
}

private fun formatPosterGenres(raw: String): String =
    raw.split(',', '，', '/', '、', ' ')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .take(3)
        .joinToString(" / ")

/**
 * 全屏海报层：HorizontalPager 横滑多张海报，底部文案与手势热区叠在图上。
 * 底部 96dp 手势热区只识别竖向拖拽，由上层详情页整层上滑遮盖海报，本层随进度淡出。
 */
@Composable
private fun PosterFullscreenLayer(
    posters: List<String>,
    pagerState: PagerState,
    pagerAlpha: () -> Float,
    title: String,
    kindLabel: String,
    year: Int,
    genres: String,
    rating: Double,
    overview: String,
    showHint: Boolean,
    onBack: () -> Unit,
    onDragStart: () -> Unit,
    onDragProgress: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onDragCancel: () -> Unit
) {
    var layerHeightPx by remember { mutableFloatStateOf(1f) }
    var chromeVisible by remember { mutableStateOf(true) }
    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0f,
        animationSpec = tween(Motion.BASE),
        label = "poster_chrome_alpha"
    )
    val dragAccum = remember { mutableFloatStateOf(0f) }
    val velocityTracker = remember { VelocityTracker() }
    val pagerScope = rememberCoroutineScope()
    val currentPage = pagerState.currentPage.coerceIn(0, (posters.size - 1).coerceAtLeast(0))

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = pagerAlpha() }
            .background(Color.Black)
            .onSizeChanged { layerHeightPx = it.height.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { chromeVisible = !chromeVisible })
            }
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            AsyncImage(
                model = posters[page],
                contentDescription = "$title 海报 ${page + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 上下暗角：保证顶部返回/页码与底部文案在任何海报上都可读
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = chromeAlpha }
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.24f to Color.Transparent,
                        0.52f to Color.Transparent,
                        0.78f to Color.Black.copy(alpha = 0.66f),
                        1f to Color.Black.copy(alpha = 0.94f)
                    )
                )
        )

        // 顶部：返回按钮 + 页码
        AnimatedVisibility(
            visible = chromeVisible,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn(tween(Motion.BASE)),
            exit = fadeOut(tween(Motion.BASE))
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, start = 14.dp, end = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .phoneGlass(CircleShape, Modifier.background(Color.Black.copy(alpha = 0.32f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape), dark = true)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "退出全屏海报",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(Radius.Pill)
                        .phoneGlass(Radius.Pill, Modifier.background(Color.Black.copy(alpha = 0.34f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), Radius.Pill), dark = true)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${currentPage + 1} / ${posters.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 底部文案：艺术化大标题 + 评分/年份/类型 + 简介 + 指示点
        AnimatedVisibility(
            visible = chromeVisible,
            modifier = Modifier.align(Alignment.BottomStart),
            enter = fadeIn(tween(Motion.BASE)),
            exit = fadeOut(tween(Motion.BASE))
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 22.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Black,
                    fontSize = 34.sp,
                    lineHeight = 38.sp,
                    letterSpacing = 0.6.sp,
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.55f),
                        offset = Offset(0f, 4f),
                        blurRadius = 14f
                    )
                ),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (rating > 0.0) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = Color(0xFFF2C078),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "%.1f".format(rating),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color(0xFFF2C078),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "/ 10",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.62f)
                        )
                    }
                }
                val facts = buildList {
                    if (year > 0) add(year.toString())
                    formatPosterGenres(genres).takeIf { it.isNotBlank() }?.let(::add)
                    add(kindLabel)
                }.joinToString("  ·  ")
                Text(
                    text = facts,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.80f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            if (overview.isNotBlank()) {
                Text(
                    text = overview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(posters.size) { i ->
                    val selected = i == currentPage
                    Box(
                        Modifier
                            .height(6.dp)
                            .width(if (selected) 20.dp else 6.dp)
                            .clip(Radius.Pill)
                            .background(
                                if (selected) Color.White else Color.White.copy(alpha = 0.38f)
                            )
                            .clickable {
                                pagerScope.launch { pagerState.animateScrollToPage(i) }
                            }
                    )
                }
            }
            }
        }

        // 底部 96dp 手势热区：按住向上拖拽驱动详情层上滑遮挡海报
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(96.dp)
                .pointerInput(posters.size) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragAccum.floatValue = 0f
                            velocityTracker.resetTracking()
                            onDragStart()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            dragAccum.floatValue += dragAmount
                            val upPx = (-dragAccum.floatValue).coerceAtLeast(0f)
                            onDragProgress((upPx / layerHeightPx).coerceIn(0f, 1f))
                        },
                        onDragEnd = {
                            val velocityY = runCatching {
                                velocityTracker.calculateVelocity().y
                            }.getOrDefault(0f)
                            onDragEnd(velocityY)
                        },
                        onDragCancel = { onDragCancel() }
                    )
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .graphicsLayer { alpha = chromeAlpha },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(
                    visible = showHint && chromeVisible,
                    enter = fadeIn(tween(Motion.BASE)),
                    exit = fadeOut(tween(Motion.BASE))
                ) {
                    Text(
                        text = "向上滑动 · 收起海报",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.86f),
                        modifier = Modifier
                            .clip(Radius.Pill)
                            .phoneGlass(Radius.Pill, Modifier.background(Color.Black.copy(alpha = 0.36f)), dark = true)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Box(
                    Modifier
                        .width(116.dp)
                        .height(4.dp)
                        .clip(Radius.Pill)
                        .background(Color.White.copy(alpha = 0.72f))
                )
            }
        }
    }
}
