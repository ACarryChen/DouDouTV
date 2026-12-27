package com.chen.doudoutv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItemsM
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Source
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.LibraryDisplayOrder
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.data.tvbox.TvBoxClient.TvBoxSite
import com.chen.doudoutv.data.scrape.ScrapeEngine
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.applyLocalFilters
import com.chen.doudoutv.ui.localFilterGroups
import com.chen.doudoutv.ui.ReturnSpot
import com.chen.doudoutv.ui.PrecomposeWindow
import com.chen.doudoutv.ui.components.AppButton
import com.chen.doudoutv.ui.components.AppButtonVariant
import com.chen.doudoutv.ui.components.ContinueCard
import com.chen.doudoutv.ui.components.GlassBarClearance
import com.chen.doudoutv.ui.components.HeroBanner
import com.chen.doudoutv.ui.components.HeroHeight
import com.chen.doudoutv.ui.components.PhoneBatchScrapeDialog
import com.chen.doudoutv.ui.components.PhoneScrapeButton
import com.chen.doudoutv.ui.components.PosterCard
import com.chen.doudoutv.ui.components.SectionTitle
import com.chen.doudoutv.ui.components.ShimmerBox
import com.chen.doudoutv.ui.components.ShimmerCard
import com.chen.doudoutv.ui.components.PhoneFilterButton
import com.chen.doudoutv.ui.components.PhoneFilterPanel
import com.chen.doudoutv.ui.components.continueTitle
import com.chen.doudoutv.ui.components.episodeLabel
import com.chen.doudoutv.ui.components.rememberBatchScrapeUiState
import com.chen.doudoutv.ui.components.CircularGlassIconButton
import com.chen.doudoutv.ui.components.LocalEffect
import com.chen.doudoutv.ui.components.PhoneEffect
import com.chen.doudoutv.ui.components.glassChipBorder
import com.chen.doudoutv.ui.components.glassChipContainer
import com.chen.doudoutv.ui.components.phoneGlass
import com.chen.doudoutv.ui.listState
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.themeBackdrop
import com.chen.doudoutv.ui.theme.Radius
import coil.imageLoader
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 首页精选大图轮播 → 继续观看 → 收藏 → 线路分类
 *
 * 懒加载策略：每个分类只展示最新 10 条（横向滑动画廊，条数由 ViewModel 控制），
 * 点「更多」进入分类浏览页再按类型/题材分页加载整库，
 * 避免一次性把几百上千个条目全部刷进首页。
 *
 * 顶栏（软件名/刷新/搜索）悬浮在轮播图之上，下滑时平滑淡出，
 * 顶到轮播图顶部时再淡入。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: LibraryViewModel,
    isTv: Boolean,
    onOpenDetail: (Long) -> Unit,
    onOpenGenre: (kind: String?, genre: String?, library: String?) -> Unit,
    onOpenCategory: (typeId: String, typeName: String) -> Unit,
    onPlay: (MediaEntity) -> Unit
) {
    val continueList by vm.continueWatching.collectAsStateWithLifecycle()
    val featured by vm.featured.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val sources by vm.enabledSources.collectAsStateWithLifecycle()

    val cardWidth = if (isTv) Prefs.posterSize.tvDp.dp else Prefs.posterSize.mobileDp.dp

    // 「继续观看」卡片长按弹出的操作菜单（TV 端的对应实现在 NfHomeScreen，走遥控器长按 OK）
    var continueMenu by remember { mutableStateOf<MediaEntity?>(null) }

    // 线路管理弹窗开关：HomeLineSelector 点「线路管理」入口时打开
    var showLineManager by remember { mutableStateOf(false) }

    // 当前生效的来源：手动选择的来源，未选择（或已删除/停用）时回退到第一个启用中的来源。
    // 回退也要跳过直播源 —— 首页内容由 Emby / TVBox 承载，LIVE 只在直播页生效，
    // 历史 homeSourceId 若停在 LIVE 上（老版本选过），这里自动落回非直播来源
    val selectedSource = sources.firstOrNull { it.id == vm.homeSourceId && it.kind != SourceKind.LIVE }
        ?: sources.firstOrNull { it.kind != SourceKind.LIVE }
        ?: sources.firstOrNull()

    // 首页内容按选中的来源/站点（线路）过滤；无来源时原样返回
    val filteredLibrary = remember(library, selectedSource?.id, vm.homeSiteKey) { vm.filterForHome(library) }
    val filteredFeatured = remember(featured, selectedSource?.id, vm.homeSiteKey) { vm.filterForHome(featured) }
    // 继续观看按「来源」过滤，不按线路过滤 —— 和 TV 端 NfHomeScreen 保持一致：
    // 同一源下各线路的追看记录汇在一行，换线路不会把追看历史拆成两份
    val filteredContinue = remember(continueList, selectedSource?.id) {
        val homeId = selectedSource?.id
        if (homeId == null) continueList else continueList.filter { it.sourceId == homeId }
    }

    // 轮播取当前线路 homeContent 的前 6 条（源站推荐顺序），来源与线路一致；
    // 没拉到线路数据时回退精选/本地库
    val heroItems = remember(filteredFeatured, filteredLibrary, vm.siteHomeItems) {
        val fromSite = vm.siteHomeItems
            .filter { it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank() }
            .distinctBy { it.id }
        if (fromSite.isNotEmpty()) {
            fromSite.take(6)
        } else {
            val primary = filteredFeatured.filter { it.backdropUrl.isNotBlank() }
            if (primary.size >= 3) primary.take(6)
            else (primary + filteredLibrary.filter { it.posterUrl.isNotBlank() }).distinctBy { it.id }.take(6)
        }
    }

    // 顶栏「压图色」：顶栏压在 Hero 大图/深色画面上时用白（图上白字恒可读）；
    // Hero 空态（392dp 占位分支，落在浅色 themeBackdrop 上）时白字/白图标会隐形，
    // 此时整条顶栏前景改用主题文字色。仅首页局部判断，不引入全局 token。
    val topBarFg = if (heroItems.isEmpty()) AppColors.TextPrimary else Color.White

    // 轮播图「刮削海报优先」：media 行上的图常常只是源站小缩略图（刮削回填是只补空，
    // 源站有图时 TMDB 那份进不了 media 行），高清海报与艺术字 Logo 走 repo.tmdbScrape 完整链路，
    // 与 TV 端 NfHomeScreen 同一套口径：
    //   ① scraped_meta 表命中 → 直接用（不看开关：读自己盘上的数据不花钱）
    //   ② 表没有且刮削开关开启 → 联网刮削（成功落表，下次不再发请求）
    //   ③ 关闭刮削 / 请求失败或超时 → 返回 null，这里记空串降级，
    //      HeroBanner 回落 media 行自己的图与文字标题
    // mediaId 传条目 id：刮到的海报/Logo/评分/简介顺带回填 media 行（只补空），
    // 详情页首帧直接受益。串行处理与 TV 端同口径：六部同时打 TMDB 容易撞限流；
    // 之前 tmdbCached 只读表，库里没刮过的片子永远拿不到高清图。查过记空串，避免重组重查。
    // 刷新轮次变化时整份作废重刮（对齐 TV 端 NfHeroMetadataCache.rollTo 的作废时机）。
    val heroArtOverrides = remember { mutableStateMapOf<Long, String>() }
    val heroLogoOverrides = remember { mutableStateMapOf<Long, String>() }
    val heroContext = LocalContext.current
    // 刮削回填会改 media 行（scrapedAt/rating/genres 等），而线路加载期间轮播回落到
    // filteredLibrary，直接用 heroItems 当 key 会被自己触发的 DB 更新反复重启：
    // 每轮先 clear 覆盖表 → 闪回源站图 → 再写回 TMDB 图，看起来就是两张海报来回闪。
    // key 只取刮削入参里不会回填的字段，线路切换则靠 homeRefreshEpoch 触发重刮。
    val heroScrapeKeys = heroItems.map { "${it.id}|${it.title}|${it.year}|${it.kind}" }
    LaunchedEffect(heroScrapeKeys, vm.homeRefreshEpoch) {
        heroArtOverrides.clear()
        heroLogoOverrides.clear()
        val missing = heroItems.filter { !heroArtOverrides.containsKey(it.id) }
        for (item in missing) {
            val m = vm.tmdbScrape(item.title, item.year, item.kind, item.id, item.genres)
            val art = m?.backdropUrl.orEmpty().ifBlank { m?.posterUrl.orEmpty() }
            val logo = m?.logoUrl.orEmpty()
            // 高清图先完整下载 + 解码进 Coil 内存缓存（尺寸与 HeroBanner 的 AsyncImage
            // 请求一致：屏宽 × HeroHeight），再写覆盖表 —— AsyncImage 换 model 时同步
            // 命中缓存立即上屏。之前直接换 model，Coil 现场下载那几秒显示层是空的，
            // 用户看到的就是「本地图轮着转 → 突然黑一下 → TMDB 图蹦出来」。
            if (art.isNotBlank()) {
                val dm = heroContext.resources.displayMetrics
                runCatching {
                    heroContext.imageLoader.execute(
                        ImageRequest.Builder(heroContext)
                            .data(art)
                            .size(dm.widthPixels, (HeroHeight.value * dm.density).toInt())
                            .build()
                    )
                }
            }
            if (logo.isNotBlank()) {
                runCatching {
                    heroContext.imageLoader.execute(ImageRequest.Builder(heroContext).data(logo).build())
                }
            }
            heroArtOverrides[item.id] = art
            heroLogoOverrides[item.id] = logo
        }
    }

    // 来源/站点（线路）选择器数据：选了 TVBox 源且站点列表已拉取 → 顶栏动态显示「线路」按钮
    val siteList = selectedSource?.id?.let { vm.homeSitesBySource[it] }.orEmpty()
    val namedSites = siteList.filter { it.key.isNotBlank() }
    val showLineButton = selectedSource?.kind == SourceKind.TVBOX && namedSites.isNotEmpty()
    val currentSite = namedSites.firstOrNull { it.key == vm.homeSiteKey }

    // 冷启动不会走 selectHomeSource，这里主动拉一次线路列表，否则顶栏「线路」入口一直不出现
    LaunchedEffect(selectedSource?.id) {
        selectedSource?.id?.let { vm.ensureHomeSites(it) }
    }

    // Emby 源的题材清单走服务端 /Genres：首页的动态分类与分类页共用这一份，
    // 本地频次聚合只认得高频题材，用户看到的就是「还是之前那几类」。
    val serverGenres = selectedSource?.id?.let { vm.embyGenres(it) }.orEmpty()
    LaunchedEffect(selectedSource?.id) {
        selectedSource?.id?.let { vm.ensureEmbyGenres(it) }
    }

    // 首页纵向位置 + 每条横向行的位置都记在 ReturnSpot：进详情再返回（这一页子树被
    // AnimatedContent 整个销毁重建）时，组合的第一帧就站在离开时的位置。
    val listState = ReturnSpot.listState(PhoneHomeKey, precompose = PrecomposeWindow.Phone)
    // 软件名淡出距离：轮播图高度的 ~55%
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val heroCollapseDist = (configuration.screenWidthDp * 0.55f).toInt()
    // 注意：alpha 计算放在 graphicsLayer 的 draw 阶段（下面 Column 里），
    // 不在这里在 composition 层读 firstVisibleItemScrollOffset —— 那会导致每像素滚动都触发整页重组

    // 背景走全 app 统一的那套光晕层：原来这里在 LazyColumn 上写死了一条
    // 「Brand@0.09 → Bg」的顶部渐变，往下整屏都是纯黑，换主题色在首页读不出来；
    // 而且挂在滚动节点上，光晕会跟着内容一起滚走。
    Box(Modifier.fillMaxSize().themeBackdrop()) {
        // 刷新只留右上角那颗按钮：下拉手势在长列表里太容易误触发整库同步
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp + GlassBarClearance)
        ) {
            // ---------- 精选大图（置顶，顶栏悬浮其上） ----------
            // 轮播区常驻：没有可推荐内容时用同高度占位，避免首页在「加载中 / 空库」之间跳版。
            item {
                if (heroItems.isNotEmpty()) {
                    // 过渡不再单独占一行：减淡带由 HeroBanner 内部悬出下边界绘制，
                    // 海报和「继续观看」之间只剩区块本身的留白
                    // 用户滚动首页期间 Hero 轮播与 Ken Burns 冻结计时（空闲 3s 后由
                    // HeroBanner 内部恢复）；isScrollInProgress 翻转才通知，不随像素滚动重组
                    val homeInteracting = remember { derivedStateOf { listState.isScrollInProgress } }
                    HeroBanner(
                        items = heroItems,
                        isTv = isTv,
                        homeInteracting = homeInteracting,
                        scrapedArts = heroArtOverrides,
                        scrapedLogos = heroLogoOverrides,
                        onOpen = { onOpenDetail(it.id) },
                        onPlay = { onPlay(it) }
                    )
                } else {
                    HeroEmpty(
                        vm = vm,
                        isTv = isTv,
                        libraryEmpty = library.isEmpty(),
                        hasCategories = vm.homeCategories.isNotEmpty()
                    )
                }
            }

            // ---------- 继续观看 ----------
            if (filteredContinue.isNotEmpty()) {
                item { SectionTitle("继续观看") }
                item {
                    LazyRow(
                        state = ReturnSpot.listState("$PhoneHomeKey/continue", precompose = PrecomposeWindow.Phone),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredContinue, key = { "cw_${it.id}" }) { item ->
                            ContinueCard(
                                item = item,
                                onClick = { onPlay(item) },
                                onLongClick = { continueMenu = item }
                            )
                        }
                    }
                }
            }

            // ---------- 收藏 ----------
            // 收藏是用户主动留下的内容，排在「继续观看」之前，与 TV 端首页同一顺序
            if (favorites.isNotEmpty()) {
                item { SectionTitle("我的收藏", trailing = { CountBadge(favorites.size) }) }
                item {
                    LazyRow(
                        state = ReturnSpot.listState("$PhoneHomeKey/fav", precompose = PrecomposeWindow.Phone),
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        items(favorites, key = { "fav_${it.id}" }) { item ->
                            Box(Modifier.width(cardWidth)) {
                                PosterCard(item = item, onClick = { onOpenDetail(item.id) }, titleBelow = true)
                            }
                        }
                    }
                }
            }

            // Emby 源：动态分区（媒体库 / 类型 / 服务端题材），只取当前 Emby 来源的数据
            val isEmbySource = selectedSource?.kind == SourceKind.EMBY
            val isLineSource = selectedSource == null || selectedSource.kind == SourceKind.TVBOX
            if (isEmbySource) {
                DynamicGallerySections(
                    library = filteredLibrary,
                    cardWidth = cardWidth,
                    serverGenres = serverGenres,
                    onMore = onOpenGenre,
                    onOpenDetail = onOpenDetail
                )
            }

            // ---------- TVBox 线路分类 section：只展示当前线路下发的分类，加载期间用骨架占位 ----------
            val homeCategories = vm.homeCategories
            val categoryLoading = vm.homeSitesLoading || vm.homeSiteLoading
            val showCategorySkeleton = isLineSource &&
                homeCategories.isEmpty() &&
                categoryLoading
            if (showCategorySkeleton) {
                repeat(3) { index ->
                    item(key = "cat_skeleton_title_$index") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            ShimmerBox(
                                modifier = Modifier
                                    .width(96.dp)
                                    .height(20.dp),
                                shape = Radius.Pill
                            )
                        }
                    }
                    item(key = "cat_skeleton_row_$index") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            items(4) { Box(Modifier.width(cardWidth)) { ShimmerCard() } }
                        }
                    }
                }
            }

            if (isLineSource && homeCategories.isNotEmpty()) {
                homeCategories.take(7).forEachIndexed { index, cat ->
                    val catItems = vm.categoryVods[cat.typeId].orEmpty()
                    val isLoading = vm.categoryPreviewLoading[cat.typeId] ?: false
                    // 首屏只预载前 2 个分类，其余等 section 真正滚进可见区再拉（见下面的 item）
                    if (index < 2) {
                        // 首次进入 composition 时懒加载前 10 条（不阻塞）
                        item(key = "cat_ensure_${cat.typeId}") {
                            // homeRefreshEpoch 变化时重新触发一次，否则刷新后分类行会一直是旧缓存
                            LaunchedEffect(cat.typeId, vm.homeRefreshEpoch) { vm.ensureCategoryPreview(cat.typeId) }
                        }
                    }
                    item(key = "cat_title_${cat.typeId}") {
                        SectionTitle(
                            cat.typeName,
                            trailing = {
                                if (catItems.isNotEmpty()) MoreLink { onOpenCategory(cat.typeId, cat.typeName) }
                                else CountBadge(catItems.size)
                            }
                        )
                    }
                    item(key = "cat_row_${cat.typeId}") {
                        // 滚进可见区才触发加载（首屏 2 个分类已由上面的 ensure 预载）
                        LaunchedEffect(cat.typeId, vm.homeRefreshEpoch) { vm.ensureCategoryPreview(cat.typeId) }
                        LazyRow(
                            state = ReturnSpot.listState("$PhoneHomeKey/cat_${cat.typeId}", precompose = PrecomposeWindow.Phone),
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            when {
                                // 加载中 → 4 个 shimmer 骨架卡
                                isLoading && catItems.isEmpty() -> {
                                    items(4) { Box(Modifier.width(cardWidth)) { ShimmerCard() } }
                                }
                                // 有数据 → 正常卡片
                                catItems.isNotEmpty() -> {
                                    items(catItems.take(10), key = { "cat_${cat.typeId}_${it.id}" }) { item ->
                                        Box(Modifier.width(cardWidth)) {
                                            PosterCard(item = item, onClick = { onOpenDetail(item.id) }, titleBelow = true)
                                        }
                                    }
                                }
                                // 加载完但该分类 Guard 返回空（如玩偶/观影线路）→ 空占位提示
                                else -> {
                                    item {
                                        Box(
                                            Modifier
                                                .width(cardWidth * 3)
                                                .height(cardWidth * 3 / 2)
                                                .padding(vertical = 12.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            Text(
                                                "暂无内容",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = AppColors.TextTertiary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }


        }

        // ---------- 透明悬浮顶栏（左软件名滚动淡出；右工具栏 + 来源/线路按钮常驻） ----------
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧：软件名 + 统计，滚动时淡出（alpha 在 draw 阶段计算，不触发 composition 重组）
            Column(
                Modifier
                    .weight(1f)
                    .graphicsLayer {
                        // 当第一个可见 item index 越过 hero（index >= 1）时，alpha 永久归零；
                        // 否则按 heroCollapseDist 内的 offset 线性淡出 —— 这样 index 切换瞬间不会闪回
                        val alpha = if (listState.firstVisibleItemIndex > 0) 0f
                        else if (heroCollapseDist == 0) 1f
                        else {
                            val raw = listState.firstVisibleItemScrollOffset.toFloat() / heroCollapseDist
                            (1f - raw).coerceIn(0f, 1f)
                        }
                        this.alpha = alpha
                    }
            ) {
                Text(
                    "DouDouTV",
                    style = MaterialTheme.typography.headlineMedium,
                    color = topBarFg,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.5.sp
                )
                Text(
                    if (vm.scanning) vm.scanMessage.ifBlank { "同步中…" }
                    else "${filteredLibrary.size} 个条目 · ${sources.size} 个来源",
                    style = MaterialTheme.typography.labelSmall,
                    color = topBarFg.copy(alpha = 0.72f)
                )
            }

            // 来源/线路/刷新三个圆形玻璃按钮：视觉 38dp，外层 48dp 触控热区
            if (sources.isNotEmpty()) {
                HomeSourceSelector(
                    sources = sources,
                    selectedId = selectedSource?.id,
                    onSelect = { vm.selectHomeSource(it) },
                    tint = topBarFg
                )
                if (showLineButton) {
                    Spacer(Modifier.width(4.dp))
                    HomeLineSelector(
                        sites = namedSites,
                        selectedKey = vm.homeSiteKey,
                        onSelect = { key, site -> vm.selectHomeSite(key, site) },
                        onManage = { showLineManager = true },
                        tint = topBarFg
                    )
                }
                Spacer(Modifier.width(4.dp))
            }

            // 右侧：刷新按钮（搜索入口已经移到底部导航栏右侧那块玻璃按钮上）
            // 刷新按钮：扫描中就地禁用并转圈（不换成别的指示器，按钮位置不跳）
            // 扫描中 → 只显示 loading 圈，不挂圆形玻璃（和正常态视觉有区分）
            if (vm.scanning) {
                Box(
                    Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = topBarFg.copy(alpha = 0.72f)
                    )
                }
            } else {
                CircularGlassIconButton(
                    icon = Icons.Filled.Refresh,
                    contentDescription = "刷新当前来源",
                    onClick = { vm.refreshHome() },
                    iconTint = topBarFg,
                    onImage = true
                )
            }
        }
    }

    // ---------- 继续观看卡片长按菜单 ----------
    continueMenu?.let { item ->
        ContinueActionDialog(
            item = item,
            onPlay = {
                continueMenu = null
                onPlay(item)
            },
            onDetail = {
                continueMenu = null
                onOpenDetail(item.id)
            },
            onClear = {
                // 只归零进度，不删媒体行：条目立刻离开「继续观看」，片子还在库里
                vm.clearWatchProgress(item.id)
                continueMenu = null
            },
            onDismiss = { continueMenu = null }
        )
    }

    // ---------- 线路管理弹窗：3 列网格，点击切换屏蔽 ----------
    val effectiveSourceId = selectedSource?.id
    if (showLineManager && effectiveSourceId != null) {
        PhoneLineManagerDialog(
            sourceId = effectiveSourceId,
            vm = vm,
            onDismiss = { showLineManager = false }
        )
    }
}

/**
 * 手机端「继续观看」卡片长按菜单：继续播放 / 查看详情 / 清除观看记录。
 *
 * 用 [AlertDialog] 而不是自制浮层 —— 手指点按的场景下系统弹窗的遮罩、焦点、
 * Back 关闭都是现成的，与来源页删除确认框（SourcesScreen）同一套视觉。
 */
@Composable
private fun ContinueActionDialog(
    item: MediaEntity,
    onPlay: () -> Unit,
    onDetail: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppColors.Surface,
        title = {
            Text(
                text = item.continueTitle,
                color = AppColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = buildString {
                        val epLabel = item.episodeLabel().takeIf { it.isNotBlank() && it != item.continueTitle }
                        if (epLabel != null) {
                            append(epLabel)
                            append(" · ")
                        }
                        append("看到 ")
                        append(continueClock(item.positionMs))
                        if (item.durationMs > 0L) {
                            append(" / ")
                            append(continueClock(item.durationMs))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                ContinueMenuAction("继续播放") { onPlay() }
                ContinueMenuAction("查看详情") { onDetail() }
                ContinueMenuAction("清除观看记录", danger = true) { onClear() }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = AppColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun ContinueMenuAction(
    text: String,
    hint: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radius.Md)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (danger) AppColors.Danger else AppColors.TextPrimary
        )
        if (!hint.isNullOrBlank()) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.TextTertiary
            )
        }
    }
}

/** 菜单里的进度时长：分够一小时才带时位 */
private fun continueClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** 手机端首页在 [ReturnSpot] 里的页面标识，纵向位置和各行横向位置都挂在它下面 */
private const val PhoneHomeKey = "phone_home"

/**
 * 动态分区：kind 基础分区 + genres 扩展分区。
 *
 * 1. kind 分区：MOVIE → 电影；SERIES → 剧集（只取顶层 kind，EPISODE 不独立分区）
 * 2. genre 分区：从所有条目的 genres 里提取（按英文逗号 / 中文逗号 / 顿号分隔），
 *    每个出现 ≥2 次的 genre 单独一个 section。Emby/TVBox 源的条目 genres 字段里
 *    通常有「动作,科幻,剧情」这样的逗号分隔字符串，拆分后能得到 3~8 个分区，
 *    解决之前只有 2~3 个 kind 分区太单调的问题。
 *
 * 条目可以同时出现在多个 section（一部科幻片既在「电影」又在「科幻」），
 * 这是主流流媒体的做法，用户接受且有利于发现内容。
 */
private const val LAZY_TAKE = 10
private const val MIN_GENRE_ITEMS = 2
private const val MAX_GENRE_SECTIONS = 4

/** 服务端题材清单可用时首页多展示几行：题材本来就更全，只给 4 行等于白换接口 */
private const val MAX_SERVER_GENRE_SECTIONS = 8

private fun LazyListScope.DynamicGallerySections(
    library: List<MediaEntity>,
    cardWidth: Dp,
    serverGenres: List<String>,
    onMore: (kind: String?, genre: String?, library: String?) -> Unit,
    onOpenDetail: (Long) -> Unit
) {
    if (library.isEmpty()) return

    // Emby 媒体库优先：条目带 libraryName 时按库铺行（NSFW/国漫 等是 CollectionFolder，不是题材）。
    // 库名已含「电影/电视剧」，不再另铺类型行免重名；无库信息（TVBox/旧数据/回退整库）才退类型+题材。
    // 首页纵向分区用**稳定排序**（按库名字母序），不跟 LibraryDisplayOrder 走条目数倒序 ——
    // 同步完某个库条目数暴涨会把它顶到第一行、挤压其他库，ReturnSpot 记住的 firstVisibleItemIndex
    // 就会指向另一个库的 section（"回到一个不存在的分类"的根因）。分类浏览页才需要热度倒序。
    val libraryBlocks = library
        .filter { it.libraryName.isNotBlank() && it.kind != MediaKind.EPISODE }
        .groupBy { it.libraryName }
        .entries.sortedBy { it.key }
    if (libraryBlocks.isNotEmpty()) {
        for ((name, items) in libraryBlocks) {
            GallerySection(
                title = name,
                items = items.distinctBy { it.id }.take(LAZY_TAKE),
                cardWidth = cardWidth,
                // Emby 媒体库 tab 结构：kind=null, genre=null, library=库名（kind 字段留给类型分区用）。
                // 这里对齐 tab 结构，否则 initialKind 传值永远匹配不上 tab.kind=null → "标签没选中"。
                onMore = { onMore(null, null, name) },
                onOpenDetail = onOpenDetail
            )
        }
        return
    }

    // 1. kind 基础分区：MOVIE / SERIES / 其他
    val kindBlocks = library
        .filter { it.kind.isNotBlank() && it.kind != MediaKind.EPISODE }
        .groupBy { it.kind }
        .entries
        .sortedBy { (kind, _) ->
            when (kind) {
                MediaKind.MOVIE -> 0
                MediaKind.SERIES -> 1
                else -> 2
            }
        }

    // 2. genre 扩展分区：候选题材名优先取服务端 /Genres 清单（Emby 源），
    //    条目仍从本地库里取（库里才有海报等可直接显示的字段）。
    //    本地聚合只按频次取前几个，冷门题材永远挤不进 —— 分类页已经改走服务端，
    //    首页这一层再按旧的频次口径排，用户看到的还是「还是之前那几类」。
    val genrePattern = Regex("[,，、/\\s]+")
    val genreToItems = mutableMapOf<String, MutableList<MediaEntity>>()
    for (item in library) {
        // distinct() 防止 genres 字段有重复标签（如 "科幻,科幻,动作"）导致同一 item 被加两次
        val parts = item.genres.split(genrePattern).map { it.trim() }.filter { it.isNotBlank() }.distinct()
        for (g in parts) {
            genreToItems.getOrPut(g) { mutableListOf() }.add(item)
        }
    }
    val serverCandidates = serverGenres
        .filter { it.isNotBlank() && it !in PhoneKindLikeGenres }
        .distinct()
    val genreBlocks = if (serverCandidates.isNotEmpty()) {
        serverCandidates
            .map { g -> g to (genreToItems[g].orEmpty().distinctBy { it.id }) }
            .filter { (_, items) -> items.size >= MIN_GENRE_ITEMS }
            .sortedByDescending { it.second.size }
            .take(MAX_SERVER_GENRE_SECTIONS)
    } else {
        // 过滤数量 < MIN_GENRE_ITEMS、kind 分区已覆盖的 genre（如「电影」genre 映射到 MOVIE kind），再按数量倒序取前 MAX_GENRE_SECTIONS
        genreToItems.entries
            .map { (g, items) -> g to items.distinctBy { it.id } }
            .filter { (g, items) -> items.size >= MIN_GENRE_ITEMS && g !in PhoneKindLikeGenres }
            .sortedByDescending { it.second.size }
            .take(MAX_GENRE_SECTIONS)
    }

    // 先 kind 后 genre
    for ((kind, items) in kindBlocks) {
        val title = when (kind) {
            MediaKind.MOVIE -> "电影"
            MediaKind.SERIES -> "剧集"
            else -> kind
        }
        GallerySection(
            title = title,
            items = items.take(LAZY_TAKE),
            cardWidth = cardWidth,
            onMore = { onMore(kind, null, null) },
            onOpenDetail = onOpenDetail
        )
    }
    for ((genre, items) in genreBlocks) {
        GallerySection(
            title = genre,
            items = items.take(LAZY_TAKE),
            cardWidth = cardWidth,
            onMore = { onMore(null, genre, null) },
            onOpenDetail = onOpenDetail
        )
    }
}

/** 横向画廊区块：最新 N 条 + 「更多」入口，超出屏幕左右滑动展示 */
private fun LazyListScope.GallerySection(
    title: String,
    items: List<MediaEntity>,
    cardWidth: Dp,
    onMore: () -> Unit,
    onOpenDetail: (Long) -> Unit
) {
    if (items.isEmpty()) return
    item { SectionTitle(title, trailing = { MoreLink(onMore) }) }
    item {
        LazyRow(
            state = ReturnSpot.listState("$PhoneHomeKey/sec_$title", precompose = PrecomposeWindow.Phone),
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            items(items, key = { "${title}_${it.id}" }) { item ->
                Box(Modifier.width(cardWidth)) {
                    PosterCard(item = item, onClick = { onOpenDetail(item.id) }, titleBelow = true)
                }
            }
        }
    }
}

/** 标题右侧的「更多 ›」入口 */
@Composable
private fun MoreLink(onMore: () -> Unit) {
    Text(
        "更多 ›",
        style = MaterialTheme.typography.labelMedium,
        color = AppColors.TextSecondary,
        modifier = Modifier
            .clip(Radius.Sm)
            .clickable(onClick = onMore)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun CountBadge(count: Int) {
    Text(
        text = "$count",
        style = MaterialTheme.typography.labelSmall,
        color = AppColors.TextTertiary
    )
}

/** 轮播区占位：和 HeroBanner 同高（TV 430dp / 手机 392dp），居中放空态说明，保证首页版式稳定 */
@Composable
private fun HeroEmpty(vm: LibraryViewModel, isTv: Boolean, libraryEmpty: Boolean, hasCategories: Boolean) {
    val h = if (isTv) 430.dp else 392.dp
    Box(
        // 不再自绘「Brand@0.14 → Bg」：这格位置本来就落在首页的 themeBackdrop 上，
        // 自己糊一层等于把刚接进来的主题背景又盖回纯黑
        Modifier
            .fillMaxWidth()
            .height(h),
        contentAlignment = Alignment.Center
    ) {
        when {
            libraryEmpty -> EmptyState(vm)
            hasCategories -> Column(
                Modifier.padding(36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "暂无推荐内容",
                    style = MaterialTheme.typography.titleLarge,
                    color = AppColors.TextPrimary
                )
                Text(
                    "可从下方分类入口浏览",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextTertiary
                )
            }
            else -> LineEmptyHint(vm.homeSitesError)
        }
    }
}

@Composable
private fun EmptyState(vm: LibraryViewModel) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "还没有内容",
            style = MaterialTheme.typography.titleLarge,
            color = AppColors.TextPrimary
        )
        Text(
            "到「来源」页添加一个 Emby 服务器或 TVBox 接口，\n回来后点右上角同步按钮",
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextTertiary
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "当前 ${vm.sources.value.size} 个来源",
            style = MaterialTheme.typography.labelSmall,
            color = AppColors.TextTertiary
        )
    }
}

/** 顶栏来源按钮：圆形玻璃磨砂，点击弹出来源选择菜单；tint 按「压图色」传入（Hero 上取前景色） */
@Composable
private fun HomeSourceSelector(
    sources: List<SourceEntity>,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    tint: Color
) {
    var expanded by remember { mutableStateOf(false) }
    // 首页来源选择屏蔽直播源：LIVE 只在直播页里选（直播页有自己的直播源选择器），
    // 首页内容（海报墙/轮播/继续观看）由 Emby / TVBox 承载，直播线路混进来只会选中一个空首页
    val homeSources = remember(sources) { sources.filter { it.kind != SourceKind.LIVE } }
    Box {
        CircularGlassIconButton(
            icon = Icons.Filled.Source,
            contentDescription = "选择来源",
            onClick = { expanded = true },
            iconTint = tint,
            onImage = true
        )
        HomePickerMenu(
            expanded = expanded,
            onDismiss = { expanded = false }
        ) {
            if (homeSources.isEmpty()) {
                DropdownMenuItem(
                    text = {
                        Text(
                            "暂无可选来源（直播源请在直播页选择）",
                            color = AppColors.TextTertiary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    enabled = false,
                    onClick = {}
                )
            }
            homeSources.forEach { src ->
                DropdownMenuItem(
                    text = {
                        Text(
                            src.name,
                            color = AppColors.TextPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = if (src.id == selectedId) {
                        { Icon(Icons.Filled.Check, contentDescription = null, tint = AppColors.BrandInk) }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(src.id)
                    }
                )
            }
        }
    }
}

/** 顶栏线路（TVBox 站点）按钮：图标样式，点击弹出线路选择菜单。
 *  菜单第一位固定为「线路管理」入口，点击屏蔽/恢复线路。tint 由调用方按「压图色」传入。 */
@Composable
private fun HomeLineSelector(
    sites: List<TvBoxSite>,
    selectedKey: String?,
    onSelect: (String?, TvBoxSite?) -> Unit,
    onManage: () -> Unit = {},
    tint: Color
) {
    var expanded by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    // 下标 +1 给「线路管理」；0 = 线路管理，1 = 全部站点，2.. = 各线路
    val selectedIndex = remember(sites, selectedKey) {
        if (selectedKey == null) 1
        else sites.indexOfFirst { it.key == selectedKey }.let { if (it < 0) 1 else it + 2 }
    }
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        val itemPx = with(density) { 48.dp.roundToPx() }
        val target = ((selectedIndex + 1) * itemPx - itemPx).coerceIn(0, scrollState.maxValue)
        scrollState.scrollTo(target)
    }
    Box {
        CircularGlassIconButton(
            icon = Icons.AutoMirrored.Filled.AltRoute,
            contentDescription = "选择线路",
            onClick = { expanded = true },
            iconTint = tint,
            onImage = true
        )
        HomePickerMenu(
            expanded = expanded,
            onDismiss = { expanded = false },
            scrollState = scrollState
        ) {
            DropdownMenuItem(
                text = { Text("线路管理", color = AppColors.TextPrimary, style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null, tint = AppColors.BrandInk) },
                onClick = { expanded = false; onManage() }
            )
            DropdownMenuItem(
                text = { Text("全部站点", color = AppColors.TextPrimary, style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = if (selectedKey == null) {
                    { Icon(Icons.Filled.Check, contentDescription = null, tint = AppColors.BrandInk) }
                } else null,
                onClick = { expanded = false; onSelect(null, null) }
            )
            sites.forEach { site ->
                DropdownMenuItem(
                    text = {
                        Text(site.name, color = AppColors.TextPrimary,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = if (selectedKey == site.key) {
                        { Icon(Icons.Filled.Check, contentDescription = null, tint = AppColors.BrandInk) }
                    } else null,
                    onClick = { expanded = false; onSelect(site.key, site) }
                )
            }
        }
    }
}

/**
 * 选择弹窗容器：固定最大高度 + 纵向滚动，来源/站点再多也不会重叠或超出屏幕。
 * 内容由调用方以纵向排列的 DropdownMenuItem 提供。
 *
 * 注意：这里不能用 LazyColumn —— DropdownMenu 会向内容请求 intrinsic 高度，
 * 而 LazyColumn 基于 SubcomposeLayout 不支持 intrinsic 测量，会直接崩溃。
 */
@Composable
private fun HomePickerMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable () -> Unit
) {
    val classic = LocalEffect.current == PhoneEffect.CLASSIC
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = if (classic) Modifier else Modifier.phoneGlass(Radius.Md, dense = true),
        containerColor = if (classic) AppColors.SurfaceHi else Color.Transparent
    ) {
        Column(
            Modifier
                .then(if (classic) Modifier.background(AppColors.SurfaceHi, Radius.Md) else Modifier)
                .padding(vertical = 6.dp)
                .heightIn(max = 240.dp)
                .verticalScroll(scrollState)
        ) {
            content()
        }
    }
}

/**
 * 手机端「线路管理」弹窗：3 列网格展示全部线路，点击切换屏蔽/恢复。
 *  屏蔽的线路右上角显示红减号。 */
@Composable
private fun PhoneLineManagerDialog(
    sourceId: Long,
    vm: LibraryViewModel,
    onDismiss: () -> Unit
) {
    var allSites by remember { mutableStateOf<List<TvBoxSite>>(emptyList()) }
    var hidden by remember(sourceId) {
        mutableStateOf(Prefs.allHiddenLines().filter { it.startsWith("$sourceId:") }.map { it.substringAfter(":") }.toSet())
    }
    LaunchedEffect(sourceId) {
        allSites = vm.allSitesForSource(sourceId)
        hidden = Prefs.allHiddenLines().filter { it.startsWith("$sourceId:") }.map { it.substringAfter(":") }.toSet()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.phoneGlass(AlertDialogDefaults.shape, dense = true),
        containerColor = if (LocalEffect.current == PhoneEffect.CLASSIC) AppColors.Surface else Color.Transparent,
        title = { Text("线路管理 · 共 ${allSites.size} 条，${hidden.size} 已屏蔽", color = AppColors.TextPrimary) },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItemsM(allSites, key = { "pmgr_${it.key}" }) { site ->
                    val isHidden = hidden.contains(site.key)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(Radius.Md)
                            .background(if (isHidden) AppColors.Surface.copy(alpha = 0.55f) else AppColors.SurfaceHi)
                            .clickable {
                                val newHidden = !isHidden
                                Prefs.setLineHidden(sourceId, site.key, newHidden)
                                hidden = if (newHidden) hidden + site.key else hidden - site.key
                                vm.reloadHomeSites(sourceId)
                            }
                            .padding(12.dp)
                    ) {
                        Text(
                            site.name,
                            color = if (isHidden) AppColors.TextSecondary.copy(alpha = 0.55f) else AppColors.TextPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isHidden) {
                            Icon(
                                Icons.Filled.RemoveCircle,
                                contentDescription = "已屏蔽",
                                tint = Color(0xFFE5484D),
                                modifier = Modifier.size(18.dp).align(Alignment.TopEnd)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成", color = AppColors.BrandInk) }
        }
    )
}

/** 库里有内容但当前来源/站点还没同步到内容时的提示；error 非空时把真实失败原因透出 */
@Composable
private fun LineEmptyHint(error: String? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            error ?: "当前来源/站点暂无内容",
            style = MaterialTheme.typography.titleLarge,
            color = AppColors.TextPrimary
        )
        Text(
            if (error != null) "点击右上角同步按钮重试，或切换其他来源/线路"
            else "点击右上角同步按钮拉取该来源的首页内容",
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextTertiary
        )
    }
}

// ================= 分类浏览页 =================

/** 分类标签：kind / genre / library 组合定义一类（都为 null = 全部）；Emby 按媒体库分区时走 library */
private data class GenreTab(val label: String, val kind: String?, val genre: String?, val library: String? = null)

/** 这些不是具体题材而是媒体类型，题材标签栏需要排除 */
private val PhoneKindLikeGenres = setOf("电影", "剧集", "电视剧", "单集", "动漫", "综艺")

private const val GENRE_PAGE_SIZE = 60

/**
 * 分类浏览页：顶部标签横滑，下方纵向海报网格分页加载。
 * 「动漫」等题材与「电影/剧集」类型共用同一套浏览体验。
 */
@Composable
fun GenreScreen(
    vm: LibraryViewModel,
    isTv: Boolean,
    initialKind: String?,
    initialGenre: String?,
    initialLibrary: String? = null,
    onBack: () -> Unit,
    onOpenDetail: (Long) -> Unit
) {
    val columns = if (isTv) 6 else 3
    val hSpacing = if (isTv) 14.dp else 9.dp

    // kind / genre / library 记在 ReturnSpot 里：进详情页再回来时不丢选中态。
    // ReturnSpot 存 String 非空值（null ?: ""），读回来空串必须翻回 null —— 否则 "" 不是 null，
    // 传给 DAO 会变成 m.kind = '' 永远不匹配，传给 GenreTab 匹配也会 miss tab.kind=null。
    val pageKey = "phone_genre_page/${initialKind}/${initialGenre}/${initialLibrary}"
    // 从 ReturnSpot 读字符串 + 空串→null 转换（ReturnSpot 存 String 非空值，null 被翻成 ""）
    val rsKind = ReturnSpot.standOf("$pageKey/kind").let { if (it.isNullOrBlank()) initialKind else it }
    val rsGenre = ReturnSpot.standOf("$pageKey/genre").let { if (it.isNullOrBlank()) initialGenre else it }
    val rsLibrary = ReturnSpot.standOf("$pageKey/library").let { if (it.isNullOrBlank()) initialLibrary else it }
    var kind by remember { mutableStateOf(rsKind) }
    var genre by remember { mutableStateOf(rsGenre) }
    var library by remember { mutableStateOf(rsLibrary) }
    LaunchedEffect(kind) { ReturnSpot.saveStand("$pageKey/kind", kind ?: "") }
    LaunchedEffect(genre) { ReturnSpot.saveStand("$pageKey/genre", genre ?: "") }
    LaunchedEffect(library) { ReturnSpot.saveStand("$pageKey/library", library ?: "") }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }
    var items by remember { mutableStateOf<List<MediaEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 纵向位置按「页 + 当前筛选」分键，进详情返回时从这一筛选上次的位置起滚
    val gridState = ReturnSpot.listState("phone_genre/${kind ?: "all"}/${genre ?: "all"}/${library ?: "all"}", precompose = PrecomposeWindow.Phone)
    val scrapeUi = rememberBatchScrapeUiState(vm)

    // Emby 来源的题材清单问服务端 /Genres：本地聚合只按频次取前 16 个，
    // 冷门题材永远挤不进，换库后也是那几个高频词 —— 用户看到的就是「分类还是旧的」。
    val genreSourceId = vm.effectiveHomeSourceId()
    val serverGenres = genreSourceId?.let { vm.embyGenres(it) }.orEmpty()
    LaunchedEffect(genreSourceId) {
        genreSourceId?.let { vm.ensureEmbyGenres(it) }
    }

    // Emby 媒体库清单（本地、离线、随同步反应式更新）：有库信息时分类按库分区（NSFW 等），
    // 优先于题材；TVBox / 无库信息时为空，回退下面的题材标签。
    val fullLibrary by vm.library.collectAsStateWithLifecycle()
    val libraries = remember(fullLibrary, genreSourceId) {
        fullLibrary.filter { it.sourceId == genreSourceId && it.libraryName.isNotBlank() && it.kind != MediaKind.EPISODE }
            .groupBy { it.libraryName }
            .entries.sortedWith(LibraryDisplayOrder)
            .map { it.key }
    }

    LaunchedEffect(serverGenres) {
        val local = runCatching { vm.genreTags() }.getOrDefault(emptyList())
        tags = if (serverGenres.isNotEmpty()) {
            // 服务端清单里混着「电影/剧集」这类类型词，去重后与顶部类型标签重复
            serverGenres.filter { it.isNotBlank() && it !in PhoneKindLikeGenres }.distinct()
        } else {
            local
        }
    }

    // 传给 DAO 前统一做空串→null 翻译：DAO 的 SQL 用 `:kind IS NULL OR m.kind = :kind` 过滤，
    // 传空串会变成 `m.kind = ''` 永远不匹配。ReturnSpot 存 null 时翻成 ""、读回来后 rsRead 虽然
    // 翻了 null，但多入口（tab 点击、ReturnSpot、initial 参数）统一在这里兜底一次更安全。
    val daoKind = if (kind.isNullOrBlank()) null else kind
    val daoGenre = if (genre.isNullOrBlank()) null else genre
    val daoLibrary = if (library.isNullOrBlank()) null else library
    LaunchedEffect(kind, genre, library) {
        loading = true
        items = runCatching { vm.browseGenre(daoKind, daoGenre, GENRE_PAGE_SIZE, 0, daoLibrary) }
            .getOrDefault(emptyList())
        loading = false
    }

    // 已刮标记：条目集合或批次轮次变化时重查一次（批次跑完 scrapeEpoch 自增）

    // 标签列表：Emby 有媒体库时按库分区（全部 + 各库）；否则预设类型 + 题材（Emby 走服务端清单，其余本地聚合）
    val tabs = remember(tags, libraries) {
        if (libraries.isNotEmpty()) {
            buildList {
                add(GenreTab("全部", null, null))
                libraries.forEach { add(GenreTab(it, null, null, it)) }
            }
        } else {
            buildList {
                add(GenreTab("全部", null, null))
                add(GenreTab("电影", MediaKind.MOVIE, null))
                add(GenreTab("剧集", MediaKind.SERIES, null))
                add(GenreTab("动漫", null, "动漫"))
                tags.forEach { add(GenreTab(it, null, it)) }
            }
        }
    }
    val currentTab = tabs.firstOrNull { it.kind == kind && it.genre == genre && it.library == library }

    // ---------- 筛选（Emby：组从当前分类数据本地聚合，选中值直接对条目做谓词过滤，不发网络请求） ----------
    // 选中态按 tab 重置：换 tab 不残留上一 tab 的选中值（与 TV 端 NfBrowseScreen 同口径）
    var filterSel by remember(kind, genre, library) { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    // 筛选面板显隐：由筛选按钮切换（面板在分类栏下方、网格上方展开）
    var filterOpen by remember { mutableStateOf(false) }
    val filterGroups = remember(items) { localFilterGroups(items) }
    val extend = remember(filterSel, filterGroups) {
        buildMap {
            filterGroups.forEachIndexed { i, g ->
                val vi = filterSel[i] ?: 0
                if (vi > 0) put(g.key.ifBlank { i.toString() }, g.value[vi].v)
            }
        }
    }
    val shown = remember(items, extend) { applyLocalFilters(items, extend) }

    // 已刮标记：条目集合或批次轮次变化时重查一次（批次跑完 scrapeEpoch 自增）
    LaunchedEffect(shown, vm.scrapeEpoch) {
        scrapeUi.refresh(shown)
    }

    // 根容器不滚动（滚动的是下面的网格），所以统一背景直接挂在它上：
    // 原来这里写死了一条「Brand@0.09 → Bg」的顶部渐变，往下整屏纯黑，换主题色在这页读不出来
    Column(
        Modifier
            .fillMaxSize()
            .themeBackdrop()
    ) {
        // ---------- 顶栏 ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "分类浏览",
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            // 刮削按钮：TMDB 没开启就整个不渲染（不留灰态）
            if (vm.scrapeEngine == ScrapeEngine.TMDB) {
                PhoneScrapeButton(
                    running = scrapeUi.running,
                    done = scrapeUi.done,
                    total = scrapeUi.total,
                    onClick = {
                        if (scrapeUi.running) scrapeUi.cancel() else scrapeUi.request(shown)
                    }
                )
            }
        }

        // ---------- 标签（渐变分隔线 + 紧凑 filter chip） ----------
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    // 两头都淡出、只在中段压一层半透明 Bg：原来收到不透明纯色时，
                    // 这条带的底边会在带主题色的背景上压出一条横线；半透明两头收口就没这个界线
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.62f to AppColors.Bg.copy(alpha = 0.5f),
                        1f to Color.Transparent
                    )
                )
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Tab 在 weight(1f) 的 LazyRow 里：数量多时横向滑动查看全部；
            // 筛选按钮固定在 LazyRow 之外的最右侧，不随 Tab 内容滚动
            val glassTabs = LocalEffect.current != PhoneEffect.CLASSIC
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 14.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(tabs) { tab ->
                    val selected = currentTab == tab
                    FilterChip(
                        selected = selected,
                        onClick = { kind = tab.kind; genre = tab.genre; library = tab.library },
                        label = { Text(tab.label, fontWeight = FontWeight.Medium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppColors.Brand,
                            selectedLabelColor = AppColors.OnBrand,
                            containerColor = if (glassTabs) glassChipContainer() else AppColors.SurfaceHi,
                            labelColor = AppColors.TextSecondary
                        ),
                        border = if (glassTabs) {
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
            // 筛选按钮：有筛选组才出现（本地聚合组为空时整个筛选功能不可用）
            if (filterGroups.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                PhoneFilterButton(
                    selectedCount = filterSel.size,
                    expanded = filterOpen,
                    onClick = { filterOpen = !filterOpen }
                )
                Spacer(Modifier.width(8.dp))
            }
        }

        // ---------- 筛选面板（筛选按钮切换显隐；分类栏下方、网格上方，平滑顶开网格） ----------
        if (filterGroups.isNotEmpty()) {
            PhoneFilterPanel(
                visible = filterOpen,
                groups = filterGroups,
                selected = filterSel,
                onPick = { gi, vi -> filterSel = if (vi == 0) filterSel - gi else filterSel + (gi to vi) },
                onReset = { filterSel = emptyMap() },
                onCollapse = { filterOpen = false }
            )
        }

        // ---------- 网格 ----------
        when {
            loading -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator(strokeWidth = 2.dp, color = AppColors.Brand) }

            shown.isEmpty() -> Text(
                if (extend.isNotEmpty()) "没有符合筛选条件的内容" else "该分类下暂无内容",
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextTertiary,
                modifier = Modifier.fillMaxWidth().padding(36.dp)
            )

            else -> LazyColumn(
                state = gridState,
                contentPadding = PaddingValues(bottom = 28.dp + GlassBarClearance)
            ) {
                item {
                    Text(
                        "共 ${shown.size} 条" + if (items.size >= GENRE_PAGE_SIZE) "（持续加载中）" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = AppColors.TextTertiary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                }
                itemsIndexed(
                    shown.chunked(columns),
                    // 带位置 + 行首 id：追加分页时已有行的 key 不变（不重新解码海报），
                    // 换筛选条件时同一位置的数据变了，key 也随之变化，不会复用上一批的卡片
                    key = { index, row -> "genre_row_${index}_${row.first().id}" },
                    contentType = { _, _ -> "genre_row" }
                ) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = if (hSpacing > 10.dp) 8.dp else 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing)
                    ) {
                        row.forEach { item ->
                            Box(Modifier.weight(1f)) {
                                PosterCard(
                                    item = item,
                                    onClick = { onOpenDetail(item.id) },
                                    scrapedRating = scrapeUi.scrapedRatings[item.id],
                                    titleBelow = true
                                )
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // 分页加载更多
                if (items.size >= GENRE_PAGE_SIZE) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (loadingMore) {
                                CircularProgressIndicator(strokeWidth = 2.dp, color = AppColors.Brand)
                            } else {
                                AppButton(
                                    text = "加载更多",
                                    onClick = {
                                        loadingMore = true
                                        scope.launch {
                                            val more = runCatching {
                                                vm.browseGenre(daoKind, daoGenre, GENRE_PAGE_SIZE, items.size, daoLibrary)
                                            }.getOrDefault(emptyList())
                                            // 追加下一页，去重防止同步间隙产生重复
                                            items = items + more.filterNot { next -> items.any { it.id == next.id } }
                                            loadingMore = false
                                        }
                                    },
                                    variant = AppButtonVariant.Neutral
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 批量刮削确认框
    if (scrapeUi.confirmVisible) {
        PhoneBatchScrapeDialog(
            total = scrapeUi.pendingTotal,
            skipped = scrapeUi.pendingSkipped,
            onConfirm = { scrapeUi.confirm() },
            onDismiss = { scrapeUi.dismiss() }
        )
    }
}

/**
 * 搜索页状态。
 *
 * 提升到导航层（PhoneApp）持有，而不是页面内部的 remember：
 * 进详情页会把搜索页踢出组合树，内部 remember 会全部丢，
 * 返回时就出现「搜索结果被清空」。状态放在导航层后，
 * 只有真正退出搜索页（返回上一级 / 切底栏）才 [clear]。
 */
class SearchUiState {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<MediaEntity>>(emptyList())

    /** 从 results 派生，保证同帧原子更新 */
    val grouped: Map<String, List<MediaEntity>> by derivedStateOf {
        results.groupBy { it.sourceName.ifBlank { "未知来源" } }
    }

    /**
     * 搜索页 LazyColumn 的稳定 item 清单（derivedStateOf 同帧原子更新）。
     * 直接把所有 section/header/row 扁平化成 item 列表，避免 composition 到 measure 之间
     * grouped 结构变化（如单线路→多线路导致 item 类型变了）→ interval 越界 → IndexOutOfBounds。
     * 每个 item 都带稳定 key，LazyColumn 只根据这个 list 发射 items，不动态 forEach grouped。
     */
    sealed interface SearchSection {
        val key: String
        data class Summary(val total: Int, val srcCount: Int) : SearchSection { override val key = "srch_sum" }
        data class SourceHeader(val srcName: String, val count: Int) : SearchSection { override val key = "srch_src_$srcName" }
        data class LineHeader(val srcName: String, val lineName: String, val count: Int) : SearchSection { override val key = "srch_line_${srcName}||$lineName" }
        data class Row(val srcName: String, val lineName: String, val items: List<MediaEntity>, val isCollapsedSource: Boolean, val isCollapsedLine: Boolean) : SearchSection {
            override val key = "srch_row_${srcName}||$lineName"
        }
    }

    val sections: List<SearchSection> by derivedStateOf {
        val out = ArrayList<SearchSection>(16)
        out += SearchSection.Summary(results.size, grouped.size)
        grouped.forEach { (srcName, itemsOfSource) ->
            val srcCollapsed = srcName in collapsedSources
            out += SearchSection.SourceHeader(srcName, itemsOfSource.size)
            if (srcCollapsed) return@forEach
            val lines = itemsOfSource.groupBy { it.playSource.ifBlank { "默认线路" } }
            if (lines.size == 1) {
                val (lineName, items) = lines.entries.first()
                out += SearchSection.Row(srcName, lineName, items, false, false)
            } else {
                lines.forEach { (lineName, items) ->
                    val expanded = "$srcName||$lineName" in expandedLines
                    out += SearchSection.LineHeader(srcName, lineName, items.size)
                    if (expanded) out += SearchSection.Row(srcName, lineName, items, false, false)
                }
            }
        }
        out
    }

    var searching by mutableStateOf(false)
    var suggestions by mutableStateOf<List<String>>(emptyList())
    var submittedKeyword by mutableStateOf("")

    /** 已完成搜索的关键字：从详情返回时据此复用结果，不重复联网搜索 */
    var searchedKeyword by mutableStateOf("")

    /** 上次搜索执行时的屏蔽版本号：屏蔽/恢复后同词也要重查，过滤或恢复结果 */
    var searchedHideEpoch by mutableStateOf(0)

    /** 热门榜缓存版本，刷新后自增以触发联想重查 */
    var hotEpoch by mutableStateOf(0)

    /**
     * 输入框焦点请求：由导航层的搜索按钮置位，页面消费后自己清掉。
     *
     * 用「置位/消费」而不是每次都自动聚焦：从详情页返回搜索页时页面会整个重建，
     * 无脑聚焦就等于每退一次详情都把输入法弹回来盖住结果列表。
     */
    var pendingFocus by mutableStateOf(false)

    /** 被折叠起来的来源（默认展开，点来源标题切换） */
    var collapsedSources by mutableStateOf<Set<String>>(emptySet())

    /** 被展开的线路面板（默认折叠，点线路标题展开；单线路来源直接展示不走这里） */
    var expandedLines by mutableStateOf<Set<String>>(emptySet())

    fun toggleSource(name: String) {
        collapsedSources = if (name in collapsedSources) collapsedSources - name else collapsedSources + name
    }

    fun toggleLine(key: String) {
        expandedLines = if (key in expandedLines) expandedLines - key else expandedLines + key
    }

    fun clear() {
        query = ""
        results = emptyList()
        searching = false
        suggestions = emptyList()
        submittedKeyword = ""
        searchedKeyword = ""
        pendingFocus = false
        collapsedSources = emptySet()
        expandedLines = emptySet()
    }
}

/**
 * 两行流式布局：子项从左到右排布，超出第一行换行，最多排两行，
 * 放不下的子项不再参与布局（当前 Compose 版本的 FlowRow 还没有 maxLines 参数）。
 */
@Composable
private fun TwoLineFlowRow(
    horizontalSpacing: Dp,
    verticalSpacing: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val hGap = horizontalSpacing.roundToPx()
        val vGap = verticalSpacing.roundToPx()
        val maxWidth = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxWidth)) }

        data class Placed(val placeable: androidx.compose.ui.layout.Placeable, val x: Int, val y: Int)
        val placed = mutableListOf<Placed>()
        var x = 0
        var y = 0
        var rowHeight = 0
        var line = 1
        for (p in placeables) {
            if (x > 0 && x + hGap + p.width > maxWidth) {
                if (line == 2) break
                line++
                y += rowHeight + vGap
                x = 0
                rowHeight = 0
            }
            placed += Placed(p, x, y)
            x += if (x == 0) p.width else hGap + p.width
            rowHeight = maxOf(rowHeight, p.height)
        }

        val width = (placed.maxOfOrNull { it.x + it.placeable.width } ?: 0)
            .coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (placed.maxOfOrNull { it.y + it.placeable.height } ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            placed.forEach { it.placeable.placeRelative(it.x, it.y) }
        }
    }
}

/**
 * 全局搜索：本地媒体库 + TVBox 远程搜索，标题模糊匹配 / 拼音首字母前缀联想。
 *
 * 输入防抖 200ms，避免每敲一个字都打一次库；状态由导航层持有，从详情返回不丢。
 */
@Composable
fun SearchScreen(
    vm: LibraryViewModel,
    isTv: Boolean,
    state: SearchUiState,
    onOpenDetail: (Long) -> Unit
) {
    var history by remember { mutableStateOf<List<String>>(Prefs.getSearchHistory()) }
    val inputFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    // 结果区的位置记录：状态在导航层，从详情返回时这一页重建，位置靠这里找回
    val resultsListState = ReturnSpot.listState("phone_search/results", precompose = PrecomposeWindow.Phone)

    // 首次进搜索页后台拉一次豆瓣热门榜，补齐联想（24h 内走本地缓存，不联网）
    LaunchedEffect(Unit) {
        if (runCatching { vm.refreshHotSuggestions() }.getOrDefault(false)) state.hotEpoch++
    }

    // 联想：输入停顿 200ms 后查库，只有用户输入是字母（拼音首字母）时才做联想
    LaunchedEffect(state.query, state.hotEpoch) {
        val q = state.query.trim()
        if (q.isEmpty()) {
            state.suggestions = emptyList()
            return@LaunchedEffect
        }
        if (state.submittedKeyword.isNotEmpty()) return@LaunchedEffect
        if (q.any { it in 'a'..'z' || it in 'A'..'Z' }) {
            delay(200)
            state.suggestions = runCatching { vm.pinyinSuggest(q.lowercase()) }.getOrDefault(emptyList())
        } else {
            state.suggestions = emptyList()
        }
    }

    // 实际搜索：只有 submittedKeyword 变化（回车/点按钮触发）才执行；
    // 从详情返回时关键字没变，直接复用已有结果，不重复搜索。
    // 本地结果先上屏（Room，几十毫秒），远程 TVBox 结果按站点流式追加：
    // 哪个站点先搜完就先把它的命中追加到列表，不再整批等到最后。
    LaunchedEffect(state.submittedKeyword, vm.hideEpoch) {
        val q = state.submittedKeyword.trim()
        if (q.isEmpty() || (q == state.searchedKeyword && state.searchedHideEpoch == vm.hideEpoch)) {
            return@LaunchedEffect
        }
        val epoch = vm.hideEpoch
        state.searchedHideEpoch = epoch
        state.searching = true
        val local = runCatching { vm.searchMedia(q) }.getOrDefault(emptyList())
        state.results = local
        state.searchedKeyword = q

        /** 把一批远程结果并进当前列表（按 remoteId 去重） */
        fun appendRemote(batch: List<MediaEntity>) {
            val seen = state.results.map { it.remoteId }.toSet()
            val merged = state.results + batch.filter { it.remoteId !in seen }
            state.results = merged
        }

        val remote = vm.searchRemote(q) { partial ->
            // 远程返回前用户可能已经发起了下一次搜索或切换了屏蔽，旧结果不能覆盖当前列表
            if (state.submittedKeyword != q || state.searchedHideEpoch != epoch) return@searchRemote
            appendRemote(partial)
            // 首批结果已经上屏，就不再让用户对着「搜索中」干等
            state.searching = false
        }
        if (state.submittedKeyword != q || state.searchedHideEpoch != epoch) return@LaunchedEffect
        appendRemote(remote)
        state.searching = false
    }

    // 点搜索按钮进来：把焦点交给输入框，键盘跟着起来，用户直接能打字。
    // 延一小会儿再要焦点 —— 转场没走完时输入框还没真正接上焦点，requestFocus 会落空。
    LaunchedEffect(state.pendingFocus) {
        if (!state.pendingFocus) return@LaunchedEffect
        delay(160)
        runCatching { inputFocus.requestFocus() }
        keyboardController?.show()
        // 消费掉：从详情页返回时页面重建也不会再抢焦点弹键盘
        state.pendingFocus = false
    }

    val hSpacing = if (isTv) 14.dp else 9.dp

    /** 提交搜索：存历史 + 触发搜索，同时把焦点从输入框交出去 */
    fun submitSearch() {
        val kw = state.query.trim()
        if (kw.isEmpty()) return
        Prefs.addSearchHistory(kw)
        history = Prefs.getSearchHistory()
        state.submittedKeyword = kw
        // 结果要占满整屏：输入框继续持有焦点，键盘就一直在列表上面；
        // 焦点不放开，从详情返回时重建的那一下还会把键盘再弹出来。
        keyboardController?.hide()
        focusManager.clearFocus()
    }

    Column(Modifier.fillMaxSize().themeBackdrop()) {
        // 搜索框：不再放返回箭头 —— 系统返回键/侧滑本来就能退出，底栏三个 Tab 也一直在，
        // 这一格留着只会把输入框挤窄，还和「输入框要占满」的直觉打架
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = {
                    state.query = it
                    // 输入变化时清除上次的搜索结果（让用户看到"正在输入"状态）
                    if (state.submittedKeyword.isNotEmpty()) {
                        state.submittedKeyword = ""
                        state.searchedKeyword = ""
                        state.results = emptyList()
                    }
                },
                placeholder = {
                    Text(
                        if (isTv) "搜索片名 / 演员 / 拼音首字母" else "搜索片名 / 拼音首字母 (如 tthr)",
                        color = AppColors.TextTertiary
                    )
                },
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(inputFocus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                trailingIcon = {
                    IconButton(onClick = { submitSearch() }) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索", tint = AppColors.BrandInk)
                    }
                }
            )
        }

        // 搜索框下方：历史（空输入/有搜索结果时显示）或联想（有输入且未搜索时显示），两者互斥
        when {
            // 有输入但还没真正搜索 → 显示联想
            state.query.isNotBlank() && state.submittedKeyword.isEmpty() && state.suggestions.isNotEmpty() -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.suggestions.take(if (isTv) 8 else 6).forEach { title ->
                        FilterChip(
                            selected = false,
                            onClick = { state.query = title },  // 只填不搜
                            label = { Text(title, maxLines = 1) },
                            modifier = Modifier.height(36.dp)
                        )
                    }
                }
            }
            // 空输入或已搜索过 → 显示历史（换行展示，最多 2 行 10 条，末尾带清空按钮）
            history.isNotEmpty() -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    TwoLineFlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 6.dp
                    ) {
                        history.take(10).forEach { kw ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    state.query = kw
                                    submitSearch()  // 点历史直接搜
                                },
                                label = { Text(kw, maxLines = 1) },
                                modifier = Modifier.height(36.dp)
                            )
                        }
                    }
                    // 清空按钮固定在历史区末尾，一次清掉全部历史（不受两行裁剪影响）
                    TextButton(
                        onClick = {
                            Prefs.clearSearchHistory()
                            history = emptyList()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(
                            Icons.Filled.Clear,
                            contentDescription = null,
                            tint = AppColors.TextTertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "清空",
                            maxLines = 1,
                            color = AppColors.TextTertiary,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        when {
            state.submittedKeyword.isEmpty() && state.query.isBlank() ->
                HintText("输入关键字或拼音首字母（如 tthr = 偷天换日），然后回车或点搜索")

            state.searching && state.results.isEmpty() -> Box(
                Modifier.fillMaxWidth().padding(40.dp),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator(strokeWidth = 2.dp, color = AppColors.Brand) }

            state.submittedKeyword.isNotEmpty() && state.results.isEmpty() ->
                HintText("没有找到「${state.submittedKeyword}」相关内容")

            // 有结果：来源 → 线路两级分组，用预先拍平的 sections 稳定列表发射 item
            else -> {
                val sections = state.sections
                LazyColumn(
                    state = resultsListState,
                    contentPadding = PaddingValues(bottom = 28.dp + GlassBarClearance)
                ) {
                    items(sections, key = { it.key }) { sec ->
                        when (sec) {
                            is SearchUiState.SearchSection.Summary -> SectionTitle("搜索结果 ${sec.total} 条 · ${sec.srcCount} 个来源")
                            is SearchUiState.SearchSection.SourceHeader -> {
                                val srcCollapsed = sec.srcName in state.collapsedSources
                                SectionTitle(
                                    sec.srcName,
                                    modifier = Modifier.clickable { state.toggleSource(sec.srcName) },
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CountBadge(sec.count)
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                Icons.Filled.ExpandMore,
                                                contentDescription = null,
                                                tint = AppColors.TextTertiary,
                                                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (srcCollapsed) -90f else 0f }
                                            )
                                        }
                                    }
                                )
                            }
                            is SearchUiState.SearchSection.LineHeader -> {
                                val expanded = "${sec.srcName}||${sec.lineName}" in state.expandedLines
                                SearchLineHeader(sec.lineName, sec.count, expanded) { state.toggleLine("${sec.srcName}||${sec.lineName}") }
                            }
                            is SearchUiState.SearchSection.Row -> SearchPosterRow(sec.srcName, sec.lineName, sec.items, isTv, hSpacing, onOpenDetail)
                        }
                    }
                }
            }
        }
    }
}

/** 搜索结果线路折叠面板的标题行：线路名 + 条数 + 箭头 */
@Composable
private fun SearchLineHeader(name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 30.dp, end = 18.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        CountBadge(count)
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = AppColors.TextTertiary,
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer { rotationZ = if (expanded) 0f else -90f }
        )
    }
}

/** 搜索结果一组影片：横向海报画廊 */
@Composable
private fun SearchPosterRow(
    srcName: String,
    lineName: String,
    items: List<MediaEntity>,
    isTv: Boolean,
    hSpacing: androidx.compose.ui.unit.Dp,
    onOpenDetail: (Long) -> Unit
) {
    LazyRow(
        state = ReturnSpot.listState("phone_search/row_${srcName}_$lineName", precompose = PrecomposeWindow.Phone),
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(hSpacing)
    ) {
        items(items, key = { "srch_${it.id}" }) { item ->
            Box(Modifier.width(cardWidthOf(isTv))) {
                PosterCard(
                    item = item,
                    onClick = { onOpenDetail(item.id) },
                    titleBelow = true
                )
            }
        }
    }
}

/** TV 海报卡片宽度，复用 HomeScreen 的 cardWidth */
private fun cardWidthOf(isTv: Boolean) = if (isTv) 136.dp else 112.dp

@Composable
private fun HintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.TextTertiary,
        modifier = Modifier.fillMaxWidth().padding(36.dp)
    )
}

/**
 * TVBox 线路分类全量浏览页。
 * 入口：首页 TVBox 动态分类 section 的「查看全部」MoreLink。
 * 分页策略：先拉 page=1（最多 72 条/页），到底后点「加载更多」继续 page++；
 * 源站若忽略 page 参数反复返回同一页，去重后没有新增即判定到底，避免「点加载更多永远不涨」。
 *
 * 顶部带当前线路的分类切换（来自 homeCategories）：进页后不用退回首页就能换分类，
 * 分类内容不落库，换分类即重新拉第一页。
 */
@Composable
fun TvBoxCategoryScreen(
    vm: LibraryViewModel,
    typeId: String,
    typeName: String,
    onBack: () -> Unit,
    onOpenDetail: (Long) -> Unit
) {
    // 列数跟随设置页「缩略图大小」：小 4 列 / 中 3 列 / 大 2 列
    val columns = when (Prefs.posterSize) {
        Prefs.PosterSize.SMALL -> 4
        Prefs.PosterSize.MEDIUM -> 3
        Prefs.PosterSize.LARGE -> 2
    }
    val hSpacing = 9.dp

    // 进页时带着首页的那个分类，之后在页内原地切换。
    // currentTypeId 记在 ReturnSpot 里：进详情页再回来（AnimatedContent 销毁重建这一页）时，
    // 不会回到路由参数里的初始 typeId，而是保留用户最后选中的那个。
    val pageKey = "phone_cat/$typeId"
    var currentTypeId by remember(typeId) {
        mutableStateOf(ReturnSpot.standOf(pageKey) ?: typeId)
    }
    // 切换时实时写回 ReturnSpot
    LaunchedEffect(currentTypeId) {
        ReturnSpot.saveStand(pageKey, currentTypeId)
    }
    val categories = vm.homeCategories
    val currentName = categories.firstOrNull { it.typeId == currentTypeId }?.typeName ?: typeName

    // ---------- 筛选（TVBox：源站 homeContent 下发的 filters，按当前分类取组） ----------
    // 选中态按分类重置：换分类不残留上一类的选中值（与 TV 端 NfBrowseScreen 同口径）
    val filterGroups = vm.homeFilters[currentTypeId].orEmpty()
    var filterSel by remember(currentTypeId) { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    // 筛选面板显隐：由筛选按钮切换（面板在分类栏下方、网格上方展开）
    var filterOpen by remember { mutableStateOf(false) }
    // 组下标 → 选中取值 v；「全部」（下标 0）不进 extend
    val extend = remember(filterSel, filterGroups) {
        buildMap {
            filterGroups.forEachIndexed { i, g ->
                val vi = filterSel[i] ?: 0
                if (vi > 0) put(g.key.ifBlank { i.toString() }, g.value[vi].v)
            }
        }
    }

    /**
     * 数据、页码、到底/失败状态全部住在 ViewModel 的分类缓存里（browseItems 那组接口），
     * 和电视端「查看全部」同一套。
     *
     * 原来这些数据记在本页的 remember 里，而进详情页会把这一页的子树整个销毁重建 ——
     * 返回即重新联网拉第 1 页，整屏先空一下再出内容；同一部影片还会被重新分配一个内存负 id，
     * 每个分类各记的滚动位置也就对不上了。改成缓存复用之后：只有第一次进入（以及刷新 /
     * 换线路）请求第 1 页，点「加载更多」请求下一页，返回上层一个请求都不发。
     */
    val vods = vm.browseItems(currentTypeId, extend)
    val loadError = vm.browseItemsError(currentTypeId, extend)
    val exhausted = vm.browseItemsEnded(currentTypeId, extend)
    val loadingMore = vods.isNotEmpty() && vm.browseItemsLoading(currentTypeId, extend)
    // 来源/线路还没选中（冷启动直接进这一页）时不该画骨架屏，否则永远转圈
    val browseReady = vm.homeSourceId != null && vm.homeSiteKey != null
    val loading = vods.isEmpty() && loadError == null && !exhausted && browseReady

    // 每个分类各记一份滚动位置
    val gridState = ReturnSpot.listState("phone_cat_$currentTypeId", precompose = PrecomposeWindow.Phone)
    val scrapeUi = rememberBatchScrapeUiState(vm)

    LaunchedEffect(currentTypeId, extend, vm.homeRefreshEpoch) {
        vm.ensureBrowsePage(currentTypeId, extend)
    }

    // 已刮标记：条目集合或批次轮次变化时重查一次（批次跑完 scrapeEpoch 自增）
    LaunchedEffect(vods, vm.scrapeEpoch) {
        scrapeUi.refresh(vods)
    }

    val loadMore: () -> Unit = { vm.loadMoreBrowsePage(currentTypeId, extend) }

    // 同 GenreScreen：根容器不滚动，统一背景直接挂在它上，替掉原来那条写死的顶部渐变
    Column(
        Modifier
            .fillMaxSize()
            .themeBackdrop()
    ) {
        // ---------- 顶栏 ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = AppColors.TextSecondary
                )
            }
            Text(
                currentName,
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            // 刮削按钮：TMDB 没开启就整个不渲染（不留灰态）
            if (vm.scrapeEngine == ScrapeEngine.TMDB) {
                PhoneScrapeButton(
                    running = scrapeUi.running,
                    done = scrapeUi.done,
                    total = scrapeUi.total,
                    onClick = {
                        if (scrapeUi.running) scrapeUi.cancel() else scrapeUi.request(vods)
                    }
                )
            }
        }

        // ---------- 分类切换（当前线路 homeContent 的 class 数组） ----------
        // 只有 1 个分类但没有筛选组时整行不渲染；有筛选组时即使单分类也要渲染（筛选按钮要有落点）
        if (categories.size > 1 || filterGroups.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Tab 在 weight(1f) 的 LazyRow 里：数量多时横向滑动查看全部；
                // 筛选按钮固定在 LazyRow 之外的最右侧，不随 Tab 内容滚动
                val glassTabs = LocalEffect.current != PhoneEffect.CLASSIC
                LazyRow(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categories, key = { "phone_cat_chip_${it.typeId}" }) { cat ->
                        val selected = cat.typeId == currentTypeId
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (cat.typeId != currentTypeId) currentTypeId = cat.typeId
                            },
                            label = {
                                Text(
                                    cat.typeName,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AppColors.Brand,
                                selectedLabelColor = AppColors.OnBrand,
                                containerColor = if (glassTabs) glassChipContainer() else AppColors.SurfaceHi,
                                labelColor = AppColors.TextSecondary
                            ),
                            border = if (glassTabs) {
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
                if (filterGroups.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    PhoneFilterButton(
                        selectedCount = filterSel.size,
                        expanded = filterOpen,
                        onClick = { filterOpen = !filterOpen }
                    )
                    Spacer(Modifier.width(12.dp))
                }
            }
        }

        // ---------- 筛选面板（筛选按钮切换显隐；分类栏下方、网格上方，平滑顶开网格） ----------
        if (filterGroups.isNotEmpty()) {
            PhoneFilterPanel(
                visible = filterOpen,
                groups = filterGroups,
                selected = filterSel,
                onPick = { gi, vi -> filterSel = if (vi == 0) filterSel - gi else filterSel + (gi to vi) },
                onReset = { filterSel = emptyMap() },
                onCollapse = { filterOpen = false }
            )
        }

        // ---------- 网格 ----------
        when {
            loading -> LazyColumn(contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp + GlassBarClearance)) {
                itemsIndexed(
                    List(9) { it }.chunked(columns),
                    key = { index, row -> "vod_skeleton_${index}_${row.first()}" },
                    contentType = { _, _ -> "vod_skeleton_row" }
                ) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing)
                    ) {
                        row.forEach { Box(Modifier.weight(1f)) { ShimmerCard() } }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            vods.isEmpty() -> Column(
                Modifier
                    .fillMaxWidth()
                    .padding(36.dp)
            ) {
                Text(
                    text = if (loadError != null) "加载失败：$loadError"
                    else if (extend.isNotEmpty()) "没有符合筛选条件的内容"
                    else "该分类下暂无内容",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextTertiary
                )
                if (loadError != null) {
                    Spacer(Modifier.height(12.dp))
                    AppButton(
                        text = "重试",
                        onClick = { vm.retryBrowsePage(currentTypeId, extend) },
                        variant = AppButtonVariant.Neutral
                    )
                }
            }

            else -> LazyColumn(
                state = gridState,
                contentPadding = PaddingValues(bottom = 28.dp + GlassBarClearance)
            ) {
                itemsIndexed(
                    vods.chunked(columns),
                    key = { index, row -> "vod_row_${index}_${row.first().id}" },
                    contentType = { _, _ -> "vod_row" }
                ) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing)
                    ) {
                        row.forEach { item ->
                            Box(Modifier.weight(1f)) {
                                PosterCard(
                                    item = item,
                                    onClick = { onOpenDetail(item.id) },
                                    scrapedRating = scrapeUi.scrapedRatings[item.id],
                                    titleBelow = true
                                )
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // 分页状态行：加载中 / 失败重试 / 加载更多 / 已到底
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            loadingMore -> CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = AppColors.Brand
                            )

                            loadError != null -> AppButton(
                                text = "加载失败，点击重试",
                                onClick = { vm.retryBrowsePage(currentTypeId, extend) },
                                variant = AppButtonVariant.Neutral
                            )

                            exhausted -> Text(
                                "没有更多了 · 共 ${vods.size} 部",
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.TextTertiary
                            )

                            else -> AppButton(
                                text = "加载更多",
                                onClick = loadMore,
                                variant = AppButtonVariant.Neutral
                            )
                        }
                    }
                }
            }
        }
    }

    // 批量刮削确认框
    if (scrapeUi.confirmVisible) {
        PhoneBatchScrapeDialog(
            total = scrapeUi.pendingTotal,
            skipped = scrapeUi.pendingSkipped,
            onConfirm = { scrapeUi.confirm() },
            onDismiss = { scrapeUi.dismiss() }
        )
    }
}
