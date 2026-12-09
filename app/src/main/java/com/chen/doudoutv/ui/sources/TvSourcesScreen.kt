package com.chen.doudoutv.ui.sources

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.components.tvCardSurface
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.themeBackdrop
import com.chen.doudoutv.ui.theme.TvText
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.Motion
import com.chen.doudoutv.ui.tv.TvButtonSize
import com.chen.doudoutv.ui.tv.TvFilterChip
import com.chen.doudoutv.ui.tv.TvMenuRow
import com.chen.doudoutv.ui.tv.TvPillButton
import com.chen.doudoutv.ui.tv.TvPagePadding
import com.chen.doudoutv.ui.tv.TvSourceMinCellWidth
import com.chen.doudoutv.ui.tv.TvTextField
import com.chen.doudoutv.ui.tv.tvClaimFocusOnEnter
import com.chen.doudoutv.ui.tv.tvFocusRoute
import com.chen.doudoutv.ui.tv.tvGridColumns
import com.chen.doudoutv.ui.tv.tvFocusRing
import com.chen.doudoutv.ui.tv.tvResumeTick

/**
 * TV 端来源管理 —— 10 英尺界面。
 *
 * 与手机端 SourcesScreen 完全分离：
 *   · 单列 → 三列大卡片网格（响应式，小屏 2 列 / 1080p 3 列 / 4K 4+ 列）
 *   · AlertDialog → 全屏遮罩面板表单（900dp 宽）
 *   · 无 TV 焦点态 → 对齐 TvPosterCard / TvPillButton 组件库焦点模式
 *   · 无删除确认 → 新增红色危险对话框，默认聚焦"取消"防误触
 *
 * 核心组件：TvSourceCard / TvSourceFormPanel / TvDeleteConfirmDialog
 *
 * TV 组件复用：TvPillButton / TvIconButton / TvBackButton（TvComponents.kt）
 */
@Composable
fun TvSourcesScreen(vm: LibraryViewModel) {
    val sources by vm.sources.collectAsStateWithLifecycle()

    // 焦点入口锚点（R7）：扫码维护按钮优先 —— 它是引导用户用手机扫码录入来源的主要入口，
    // 遥控器进来先让它站着；退出播放器或退回来时也恢复到这里。
    val pairButtonFocus = remember { FocusRequester() }
    val firstCardFocus = remember { FocusRequester() }
    val resumeTick = tvResumeTick()
    tvClaimFocusOnEnter(
        tick = resumeTick,
        anchorsProvider = { listOfNotNull(pairButtonFocus) },
        settleMillis = 120,
        keepTop = true
    )

    var showAdd by remember { mutableStateOf(false) }
    var showPair by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SourceEntity?>(null) }
    var deleting by remember { mutableStateOf<SourceEntity?>(null) }
    // 卡片 OK 键打开的功能菜单（启停/刷新/编辑/删除）
    var menuSource by remember { mutableStateOf<SourceEntity?>(null) }

    val activeHomeId = vm.effectiveHomeSourceId()
    val embys = remember(sources) { sources.filter { it.kind == SourceKind.EMBY } }
    val tvboxes = remember(sources) { sources.filter { it.kind == SourceKind.TVBOX } }
    val lives = remember(sources) { sources.filter { it.kind == SourceKind.LIVE } }

    // 直播页空态「前往来源页录入」的跨页一次性意图：拉起添加面板并预选「直播源」
    // 默认选 TVBox —— 它不需要服务器地址/登录，对新用户最友好；Emby 需要额外服务端
    var addKind by remember { mutableStateOf(SourceKind.TVBOX) }
    val autoAdd by vm.autoAddSource.collectAsStateWithLifecycle()
    LaunchedEffect(autoAdd) {
        if (autoAdd) {
            addKind = SourceKind.LIVE
            showAdd = true
            vm.consumeAutoAddSource()
        }
    }
    // 面板收起后回落默认类型，之后手动「添加来源」仍从 TVBox 起
    LaunchedEffect(showAdd) {
        if (!showAdd) addKind = SourceKind.TVBOX
    }

    BoxWithConstraints {
        val screenWidth = maxWidth
        val cardGap = 16.dp
        // 列数与海报网格走同一套算法：最小格宽 280dp、左右各 40dp（= 网格真正的内边距）。
        // 1080p 排三列、4K 排六列，小屏最少三列（不让大卡摊成一条）。
        val columns = tvGridColumns(
            screenWidth = screenWidth,
            minCellWidth = TvSourceMinCellWidth,
            maxColumns = 6,
            minColumns = 3
        )
        // 卡宽按网格真正的左右内边距算：原来写的是 72dp（左右各 36），
        // 而网格两侧各留了 40dp，差出来的 8dp 全落在最后一列上，卡片右边会被裁掉一点。
        val usableWidth = screenWidth - TvPagePadding * 2
        val cardWidth = (usableWidth - cardGap * (columns - 1)) / columns
        // 卡片高度按内容实测反推：56dp 图标去掉后，正文只剩「名称行 28 / 徽章行 24 / URL 24」
        // 加间距 22，底下是「分割线 1 + 间距 12 + 统计行 ~20」，连同上下各 14dp 内边距约 159dp。
        // 原来的 0.72 比例 + 210dp 下限是带图标那一版留下的，多出来的 51dp 全被 SpaceBetween
        // 撑成 URL 和分割线之间的空洞。这里留 17dp 余量，既不再空，也不至于把统计行挤出去。
        // 高度压缩：从 176-210dp 降到 152-190dp。
        // 原来卡片里名称→徽章 10dp、徽章→URL 12dp、URL→分割线 12dp、分割线→统计 12dp，
        // 中间三处大 spacer 合计 46dp。现在各段缩到 6+6+4 = 16dp，省 30dp 空间。
        val cardHeight = (cardWidth * 0.54f).coerceIn(160.dp, 198.dp)

        Box(Modifier.fillMaxSize().themeBackdrop()) {

            // ========== 顶部栏 ==========
            Row(
                Modifier.fillMaxWidth().padding(top = 0.dp, start = TvPagePadding, end = TvPagePadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column {
                        Text(
                            text = "视频来源",
                            style = MaterialTheme.typography.headlineMedium,
                            color = TvText.Title,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "支持 Emby 媒体服务器、TVBox 接口与直播源 · 共 ${sources.size} 个来源",
                            style = MaterialTheme.typography.labelSmall,
                            color = TvText.Meta
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (vm.scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AppColors.Brand
                        )
                        Text(
                            text = "同步中…",
                            style = MaterialTheme.typography.labelMedium,
                            color = TvText.Body
                        )
                    }
                    // 扫码维护是主要入口（primary=true），遥控器进来焦点先落它；
                    // 向下显式路由到首张卡片，不让焦点穿越分组头直接跳去第二张
                    TvPillButton(
                        text = "扫码维护",
                        primary = true,
                        size = TvButtonSize.Sm,
                        icon = Icons.Filled.QrCode,
                        modifier = Modifier
                            .focusRequester(pairButtonFocus)
                            .tvFocusRoute(down = firstCardFocus),
                        onClick = { showPair = true }
                    )
                    // 添加来源是次入口（primary=false），和扫码维护共享 TvPillButton 规范 ——
                    // 同圆角、同字号、同焦点白边，只是没有品牌渐变实底
                    TvPillButton(
                        text = "添加来源",
                        primary = false,
                        size = TvButtonSize.Sm,
                        icon = Icons.Filled.Add,
                        onClick = { showAdd = true }
                    )
                }
            }

            // ========== 内容区 ==========
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize().padding(top = 110.dp, start = TvPagePadding, end = TvPagePadding, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(cardGap),
                verticalArrangement = Arrangement.spacedBy(cardGap),
                contentPadding = PaddingValues(top = 4.dp)
            ) {
                // ---- Emby 分组标题 ----
                if (embys.isNotEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(this.maxLineSpan) }) {
                        TvGroupHeader(title = "Emby", count = embys.size)
                    }
                    itemsIndexed(embys, key = { _, src -> "emby-${src.id}" }) { index, src ->
                        // 每张卡 ↑ 都明确回到扫码维护按钮 —— 不穿越分组头导致方向感丢失；
                        // Emby 组首张额外挂 firstCardFocus，让顶栏扫码维护按钮 ↓ 能显式路由到这里
                        val isFirstEmby = index == 0
                        val extra = Modifier.tvFocusRoute(up = pairButtonFocus)
                            .then(if (isFirstEmby) Modifier.focusRequester(firstCardFocus) else Modifier)
                        TvSourceCard(
                            source = src,
                            width = cardWidth,
                            height = cardHeight,
                            isActiveHome = src.id == activeHomeId,
                            busy = vm.isSourceSyncing(src.id),
                            count = vm.sourceCounts[src.id],
                            lastSync = vm.lastSyncOf(src.id),
                            extraModifier = extra,
                            onMenu = { menuSource = src }
                        )
                    }
                }

                // ---- TVBox 分组标题 ----
                if (tvboxes.isNotEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(this.maxLineSpan) }) {
                        TvGroupHeader(title = "TVBox", count = tvboxes.size)
                    }
                    itemsIndexed(tvboxes, key = { _, src -> "tvbox-${src.id}" }) { index, src ->
                        val isFirstTvbox = index == 0 && embys.isEmpty()
                        val extra = Modifier.tvFocusRoute(up = pairButtonFocus)
                            .then(if (isFirstTvbox) Modifier.focusRequester(firstCardFocus) else Modifier)
                        TvSourceCard(
                            source = src,
                            width = cardWidth,
                            height = cardHeight,
                            isActiveHome = src.id == activeHomeId,
                            busy = vm.isSourceSyncing(src.id),
                            count = vm.sourceCounts[src.id],
                            lastSync = vm.lastSyncOf(src.id),
                            extraModifier = extra,
                            onMenu = { menuSource = src }
                        )
                    }
                }

                // ---- 直播源分组标题 ----
                if (lives.isNotEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(this.maxLineSpan) }) {
                        TvGroupHeader(title = "直播源", count = lives.size)
                    }
                    itemsIndexed(lives, key = { _, src -> "live-${src.id}" }) { index, src ->
                        val isFirstLive = index == 0 && embys.isEmpty() && tvboxes.isEmpty()
                        val extra = Modifier.tvFocusRoute(up = pairButtonFocus)
                            .then(if (isFirstLive) Modifier.focusRequester(firstCardFocus) else Modifier)
                        TvSourceCard(
                            source = src,
                            width = cardWidth,
                            // 直播源行高单独收紧（内容实测约 131dp + 紧凑内边距 18dp ≈ 149dp，留余量）：
                            // Emby / TVBox 仍用 cardHeight，共享列宽不变，互不影响
                            // LIVE 卡也跟着压缩到 136-152dp，和 Emby/TVBox 保持同一张网格的视觉密度
                            height = (cardWidth * 0.44f).coerceIn(136.dp, 152.dp),
                            isActiveHome = src.id == activeHomeId,
                            busy = vm.isSourceSyncing(src.id),
                            count = vm.sourceCounts[src.id],
                            lastSync = vm.lastSyncOf(src.id),
                            dense = true,
                            extraModifier = extra,
                            onMenu = { menuSource = src }
                        )
                    }
                }

                // ---- 空态提示 ----
                if (sources.isEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(this.maxLineSpan) }) {
                        TvEmptySourcesHint()
                    }
                }
            }
        }
    }

    // ========== 添加 / 编辑表单 ==========
    if (showAdd) {
        TvSourceFormPanel(
            initial = null,
            initialKind = addKind,
            onDismiss = { showAdd = false },
            onConfirm = { name, kind, location, user, pass ->
                vm.addSource(name, kind, location, user, pass)
                showAdd = false
            }
        )
    }
    editing?.let { src ->
        TvSourceFormPanel(
            initial = src,
            onDismiss = { editing = null },
            onConfirm = { name, kind, location, user, pass ->
                vm.updateSource(src.id, name, kind, location, user, pass)
                editing = null
            }
        )
    }

    // ========== 手机扫码维护（服务只在这一层存活） ==========
    if (showPair) {
        TvPairPanel(vm = vm, onDismiss = { showPair = false })
    }

    // ========== 删除二次确认 ==========
    deleting?.let { src ->
        TvDeleteConfirmDialog(
            source = src,
            itemCount = vm.sourceCounts[src.id] ?: 0,
            onDismiss = { deleting = null },
            onConfirm = {
                vm.removeSource(src)
                deleting = null
            }
        )
    }

    // ========== 卡片功能菜单（OK 键弹出） ==========
    menuSource?.let { src ->
        TvSourceActionDialog(
            source = src,
            busy = vm.isSourceSyncing(src.id),
            isActiveHome = src.id == activeHomeId,
            onToggle = {
                vm.toggleSourceEnabled(src)
                menuSource = null
            },
            onRefresh = {
                // Emby 未登录时「刷新」实际是重新登录
                if (src.kind == SourceKind.EMBY && src.token.isBlank()) vm.reloginEmby(src)
                else vm.scanOne(src)
                menuSource = null
            },
            onEdit = {
                editing = src
                menuSource = null
            },
            onDelete = {
                deleting = src
                menuSource = null
            },
            onDismiss = { menuSource = null }
        )
    }
}

/* ========================================================
   分组标题
   ======================================================== */
@Composable
private fun TvGroupHeader(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = TvText.Title,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "$count 个已配置",
            style = MaterialTheme.typography.labelSmall,
            color = TvText.Meta
        )
    }
}

/* ========================================================
   空态提示
   ======================================================== */
@Composable
private fun TvEmptySourcesHint() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "还没有添加来源",
            style = MaterialTheme.typography.headlineSmall,
            color = TvText.Title,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "· Emby：填服务器地址与账号密码，自动登录换 Token\n" +
                "· TVBox：填 TVBox 配置 JSON 地址（需包含 spider 与 type=3 站点）\n" +
                "· 直播源：填 m3u8 / txt / json 频道列表地址",
            style = MaterialTheme.typography.bodyMedium,
            color = TvText.Meta
        )
    }
}

/* ========================================================
   来源状态圆点颜色 —— 与手机端保持一致
   ======================================================== */
private fun tvStatusColor(source: SourceEntity): Color = when {
    !source.enabled -> AppColors.Disabled
    source.kind == SourceKind.EMBY && source.token.isBlank() -> AppColors.Warn
    else -> AppColors.Ok
}

/* ========================================================
   TvSourceCard —— 响应式卡片
   焦点模式完全对齐 TvPosterCard
   ======================================================== */
@Composable
private fun TvSourceCard(
    source: SourceEntity,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    isActiveHome: Boolean,
    busy: Boolean,
    count: Int?,
    lastSync: Long,
    // 直播源卡片走紧凑内边距：内容一项不少，卡片更矮，单屏多放行；Emby/TVBox 保持原排版
    dense: Boolean = false,
    // 外部注入的额外 Modifier：焦点路由（up/down）、入口 anchor 的 focusRequester 等。
    // 放到最前面，让内部的 width/height/graphicsLayer/tvCardSurface 都能覆盖掉冲突。
    extraModifier: Modifier = Modifier,
    onMenu: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1f,
        animationSpec = tween(Motion.FAST),
        label = "source-card"
    )

    val disabledAlpha = if (!source.enabled) 0.5f else 1f

    Box(
        extraModifier
            .width(width)
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = disabledAlpha }
            .tvCardSurface(Radius.Md, focused, borderWidth = 2.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onMenu
            )
            .focusable(interactionSource = interaction)
    ) {
        Column(
            Modifier.fillMaxSize().padding(if (dense) 9.dp else 14.dp),
            // 不再用 Arrangement.SpaceBetween —— 它会把上半部分（名称+徽章+URL）
            // 和下半部分（分割线+统计）硬撑到卡片顶底，中间空洞由剩余高度填，
            // 卡片一矮就露馅。改成 Arrangement.SpaceEvenly 让行之间的间距均匀但紧凑
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            // 上半部分：名称 + 状态圆点 + 徽章 + URL
            Column(modifier = Modifier.fillMaxWidth()) {
                // 第一行：来源名称与启用状态圆点同一水平线。
                // 原来这里是「图标 + 圆点」独占一行、名称另起一行，56dp 的图标把卡片撑到
                // 比 cardHeight 下限（210dp）还高，底部那行统计被裁掉一截。
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = source.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = TvText.Title,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(tvStatusColor(source))
                    )
                }

                Spacer(Modifier.height(6.dp))

                // 徽章行
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TvKindBadge(kind = source.kind)
                    if (isActiveHome && source.enabled) {
                        Box(
                            Modifier
                                .background(AppColors.Brand.copy(alpha = 0.16f), Radius.Sm)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "使用中",
                                style = MaterialTheme.typography.labelSmall,
                                color = AppColors.BrandSoft,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    if (!source.enabled) {
                        Box(
                            Modifier
                                .background(AppColors.SurfaceHi, Radius.Sm)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "已停用",
                                style = MaterialTheme.typography.labelSmall,
                                color = TvText.Meta,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // URL
                Text(
                    text = source.location,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvText.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 底部：分割线 + 统计信息 —— 分割线不再额外占 12dp 间距，改成 4dp
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    Modifier.fillMaxWidth().height(1.dp).background(AppColors.SurfaceHi)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        // LIVE 源不显示「N 部」：itemCount 统计的是 Emby/TVBox 的 MediaEntity，
                        // LIVE 源不写 media 表，数字要么是 0 要么是别的库串过来的
                        if (source.kind != SourceKind.LIVE) {
                            count?.let {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = androidx.compose.material.icons.Icons.Filled.Movie,
                                        contentDescription = null,
                                        tint = TvText.Body,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "$it 部",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TvText.Body
                                    )
                                }
                            }
                        }
                        if (source.kind == SourceKind.EMBY) {
                            if (source.token.isBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = androidx.compose.material.icons.Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = AppColors.Warn,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "登录失效",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = AppColors.Warn
                                    )
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = androidx.compose.material.icons.Icons.Filled.Person,
                                        contentDescription = null,
                                        tint = TvText.Body,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = source.username.ifBlank { "—" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TvText.Body
                                    )
                                }
                            }
                        }
                        if (source.kind == SourceKind.LIVE) {
                            // 与手机端来源卡统计行保持一致：「LIVE 源 · 实时频道」
                            Text(
                                text = "LIVE 源 · 实时频道",
                                style = MaterialTheme.typography.labelMedium,
                                color = TvText.Body
                            )
                        }
                    }
                    // 同步中：进度环挪到统计行右端，替掉「多久没同步」这一项。
                    // 原先挂在卡片右上角，而名称去掉了图标、状态圆点提到同一行占住右上角，
                    // 26dp 的环正好压住圆点（x/w-44..w-18 与 y/18..44 都重叠），看着像圆点坏了。
                    if (busy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = AppColors.Brand
                            )
                            Text(
                                text = "同步中",
                                style = MaterialTheme.typography.labelSmall,
                                color = TvText.Meta
                            )
                        }
                    } else if (source.kind != SourceKind.LIVE) {
                        // LIVE 源没有同步时间概念（lastSyncAt 恒 0，会显示成「从未同步」），
                        // 手机端 LIVE 卡也没有这一项 —— 这里同样不显示
                        Text(
                            text = tvRelativeTime(lastSync),
                            style = MaterialTheme.typography.labelSmall,
                            color = TvText.Meta
                        )
                    }
                }
            }
        }
    }
}

/* ========================================================
   TvKindBadge —— 三端来源类型徽章
   Emby 品牌红 · TVBox 青蓝 · LIVE 鲜绿
   ======================================================== */
@Composable
private fun TvKindBadge(kind: SourceKind) {
    // 三端来源类型各配一个语义色：Emby 走主品牌红（服务器/登录），
    // TVBox 走青蓝（接口聚合），LIVE 走鲜绿（直播在线感）。
    // 之前只有 Emby 有颜色、其余两端都用灰色 SurfaceHi，视觉上像"没激活"的次要标签。
    val (bg, fg, label) = when (kind) {
        SourceKind.EMBY -> Triple(AppColors.Brand.copy(alpha = 0.16f), AppColors.Brand, "EMBY")
        SourceKind.TVBOX -> Triple(
            androidx.compose.ui.graphics.Color(0xFF06B6D4).copy(alpha = 0.18f),
            androidx.compose.ui.graphics.Color(0xFF22D3EE),
            "TVBOX"
        )
        SourceKind.LIVE -> Triple(
            AppColors.Ok.copy(alpha = 0.16f),
            AppColors.Ok,
            "LIVE"
        )
    }
    Box(
        Modifier.background(bg, Radius.Sm).padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/* ========================================================
   卡片功能菜单（OK 键弹出）
   ======================================================== */
@Composable
private fun TvSourceActionDialog(
    source: SourceEntity,
    busy: Boolean,
    isActiveHome: Boolean,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val rootFocus = remember { FocusRequester() }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { rootFocus.requestFocus() }
        kotlinx.coroutines.delay(140)
        runCatching { firstFocus.requestFocus() }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            // 焦点根容器：阻止焦点从菜单逃逸到下层网格
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Back) {
                    onDismiss()
                    true
                } else false
            },
        contentAlignment = Alignment.Center
    ) {
        // 宽度按设备自适应：屏幕宽度的 20% 就够（只有 4 个短菜单项），
        // 同时给一个最小宽度兜底，避免小密度设备上文字被压得放不下。
        val dialogWidth = (maxWidth * 0.2f).coerceIn(280.dp, 460.dp)
        Surface(
            modifier = Modifier.width(dialogWidth),
            shape = Radius.Lg,
            color = AppColors.Surface,
            shadowElevation = 24.dp
        ) {
            Column(Modifier.padding(vertical = 24.dp)) {
                Column(Modifier.padding(horizontal = 26.dp)) {
                    Text(
                        text = source.name,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TvText.Title,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append(if (source.kind == SourceKind.EMBY) "Emby 媒体服务器" else if (source.kind == SourceKind.TVBOX) "TVBox 接口" else "直播源")
                            append(" · ")
                            append(if (source.enabled) "已启用" else "已停用")
                            if (isActiveHome) append(" · 使用中")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TvText.Meta
                    )
                }
                Spacer(Modifier.height(18.dp))
                Column(
                    Modifier.padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 启用/停用共用一个条目，按当前状态切换文案
                    TvMenuRow(
                        text = if (source.enabled) "停用" else "启用",
                        hint = if (isActiveHome && source.enabled) "当前首页使用中" else null,
                        modifier = Modifier.focusRequester(firstFocus),
                        onClick = onToggle
                    )
                    TvMenuRow(
                        text = if (source.kind == SourceKind.EMBY && source.token.isBlank()) "重新登录" else "刷新同步",
                        hint = if (busy) "同步中…" else null,
                        onClick = onRefresh
                    )
                    TvMenuRow(text = "编辑来源", onClick = onEdit)
                    TvMenuRow(text = "删除来源", danger = true, onClick = onDelete)
                }
            }
        }
    }
}

/* ========================================================
   相对时间（与手机端保持一致）
   ======================================================== */
private fun tvRelativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    if (diff < 0) return "刚刚"
    val minutes = diff / 60_000
    return when {
        minutes <= 0L -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天前"
        else -> "${minutes / (60 * 24 * 30)} 个月前"
    }
}

/* ========================================================
   TvSourceFormPanel —— 全屏遮罩表单面板
   不用 AlertDialog —— Leanback 上焦点导航困难
   ======================================================== */
@Composable
private fun TvSourceFormPanel(
    initial: SourceEntity?,
    initialKind: SourceKind = SourceKind.TVBOX,
    onDismiss: () -> Unit,
    onConfirm: (String, SourceKind, String, String, String) -> Unit
) {
    var kind by remember { mutableStateOf(initial?.kind ?: initialKind) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var location by remember { mutableStateOf(initial?.location ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var inputEditing by remember { mutableStateOf(false) }

    // Dialog 焦点根容器 + 第一个输入框焦点
    val dialogRootFocus = remember { FocusRequester() }
    val nameFieldFocus = remember { FocusRequester() }
    // Dialog 首次显示时，先让 Box 成为焦点根，再延迟 requestFocus 到「来源名称」输入框
    LaunchedEffect(Unit) {
        runCatching { dialogRootFocus.requestFocus() }
        kotlinx.coroutines.delay(160)
        runCatching { nameFieldFocus.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            // focusRequester + focusable 让 Box 成为 Dialog 的焦点子树根容器，
            // 阻止焦点从 Dialog 内部逃逸到上层 LazyVerticalGrid 的卡片
            .focusRequester(dialogRootFocus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Back && !inputEditing) {
                    onDismiss()
                    true
                } else false
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.62f).fillMaxSize(0.90f),
            shape = Radius.Lg,
            color = AppColors.Surface,
            shadowElevation = 24.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                // 标题区
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                colors = listOf(AppColors.Brand.copy(alpha = 0.10f), Color.Transparent)
                            )
                        )
                        .padding(horizontal = 36.dp, vertical = 22.dp)
                ) {
                    Column {
                        Text(
                            text = if (initial == null) "添加视频来源" else "编辑视频来源",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TvText.Title,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // 表单区：必须用 weight(1f)，否则 fillMaxSize 的 LazyColumn 会吃掉全部高度，
                // 底部「取消/保存」按钮被挤到 0 高度而看不见
                androidx.compose.foundation.lazy.LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 36.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 类型选择器：一行两个紧凑 chip，不再用大卡片占掉半个屏幕
                    item {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "来源类型",
                                style = MaterialTheme.typography.labelMedium,
                                color = TvText.Body
                            )
                            Spacer(Modifier.width(4.dp))
                            TvFilterChip(
                                text = "TVBox",
                                selected = kind == SourceKind.TVBOX,
                                onClick = { kind = SourceKind.TVBOX }
                            )
                            TvFilterChip(
                                text = "Emby",
                                selected = kind == SourceKind.EMBY,
                                onClick = { kind = SourceKind.EMBY }
                            )
                            TvFilterChip(
                                text = "直播源",
                                selected = kind == SourceKind.LIVE,
                                onClick = { kind = SourceKind.LIVE }
                            )
                        }
                    }

                    // 名称（**第一个可聚焦字段 —— Dialog 显示时自动 requestFocus 这里**）
                    item {
                        TvFormField(
                            label = "来源名称",
                            required = true,
                            value = name,
                            focusRequester = nameFieldFocus,
                            placeholder = if (kind == SourceKind.EMBY) "例如：我的 NAS 影库" else if (kind == SourceKind.TVBOX) "例如：主线路" else "例如：凤凰直播",
                            onEditingChange = { inputEditing = it },
                            onValueChange = { name = it }
                        )
                    }

                    // 服务器地址 / TVBox 配置
                    item {
                        TvFormField(
                            label = if (kind == SourceKind.EMBY) "服务器地址" else if (kind == SourceKind.TVBOX) "TVBox 配置地址" else "直播源地址",
                            required = true,
                            value = location,
                            placeholder = if (kind == SourceKind.EMBY) "https://emby.example.com" else if (kind == SourceKind.TVBOX) "https://example.com/tvbox.json" else "https://…/live.m3u8 或 .txt 或 .json",
                            keyboardType = KeyboardType.Uri,
                            onEditingChange = { inputEditing = it },
                            onValueChange = { location = it }
                        )
                        Spacer(Modifier.height(6.dp))
                    }

                    // Emby 账号 + 密码
                    if (kind == SourceKind.EMBY) {
                        item {
                            TvFormField(
                                label = "用户名",
                                required = true,
                                value = username,
                                placeholder = "admin",
                                onEditingChange = { inputEditing = it },
                                onValueChange = { username = it }
                            )
                        }
                        item {
                            TvFormField(
                                label = "密码",
                                required = true,
                                value = password,
                                placeholder = "••••••••",
                                isPassword = true,
                                onEditingChange = { inputEditing = it },
                                onValueChange = { password = it }
                            )
                        }
                    }

                    // 启用说明
                    if (kind == SourceKind.EMBY) {
                        item {
                            Text(
                                text = "添加时会自动登录并保存会话，下次启动无需重新输入密码",
                                style = MaterialTheme.typography.labelSmall,
                                color = TvText.Meta
                            )
                        }
                    }
                }

                // 按钮区：只留一条顶部弱分隔线。
                // 之前这里画的是整圈 1dp 直角矩形（还比卡片多缩了 48/28dp），
                // 胶囊自己聚焦时又有一圈 2dp 白边，两套边框叠在一起就是「按钮外面又套一个框」；
                // 而且那个矩形 0 圆角和卡片 20dp 圆角本来也对不齐。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val inset = 36.dp.toPx()
                            drawLine(
                                color = TvText.Hairline,
                                start = Offset(inset, 0f),
                                end = Offset(size.width - inset, 0f),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        // 横向内边距跟表单区（contentPadding 36dp）取同一个值，按钮右边缘才对得上输入框
                        .padding(horizontal = 36.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvPillButton(
                        text = "取消",
                        primary = false,
                        size = TvButtonSize.Lg,
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(16.dp))
                    TvPillButton(
                        text = if (initial == null) "添加来源" else "保存",
                        primary = true,
                        size = TvButtonSize.Lg,
                        onClick = {
                            val trimmedName = name.trim()
                            val trimmedLoc = location.trim()
                            if (trimmedName.isBlank() || trimmedLoc.isBlank()) return@TvPillButton
                            onConfirm(
                                trimmedName, kind, trimmedLoc,
                                if (kind == SourceKind.EMBY) username.trim() else "",
                                if (kind == SourceKind.EMBY) password else ""
                            )
                        }
                    )
                }
            }
        }
    }
}

/* ========================================================
   TvFormField —— 60dp 大号输入框
   ======================================================== */
@Composable
private fun TvFormField(
    label: String,
    required: Boolean = false,
    value: String,
    placeholder: String,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    focusRequester: FocusRequester? = null,
    onEditingChange: (Boolean) -> Unit = {},
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = TvText.Body
            )
            if (required) {
                Box(Modifier.size(6.dp).background(AppColors.Danger, CircleShape))
            }
        }
        TvTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            focusRequester = focusRequester,
            placeholder = placeholder,
            isPassword = isPassword,
            keyboardType = keyboardType,
            imeAction = ImeAction.Next,
            onEditingChange = onEditingChange,
            height = 60.dp,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = TvText.Title)
        )
    }
}

/* ========================================================
   TvDeleteConfirmDialog —— 删除二次确认对话框
   红色危险视觉 + 默认聚焦"取消"防误触
   ======================================================== */
@Composable
private fun TvDeleteConfirmDialog(
    source: SourceEntity,
    itemCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val rootFocus = remember { FocusRequester() }
    val cancelRequester = remember { FocusRequester() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.7f))
            // 遮罩自己要成为可聚焦根并接住 Back：否则 Back 会落到导航层的 pop()，
            // 用户只是想关掉确认框，结果整个退出来源页（同页另外两个面板都是这么拦的）。
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.width(640.dp),
            shape = Radius.Lg,
            color = AppColors.Surface,
            shadowElevation = 24.dp
        ) {
            Column {
                // 标题行
                Row(
                    Modifier.fillMaxWidth().padding(28.dp, 24.dp, 28.dp, 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // 警告图标
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(AppColors.Danger.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = androidx.compose.material.icons.Icons.Filled.Warning,
                            contentDescription = null,
                            tint = AppColors.Warn,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "删除来源？",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TvText.Title,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "将移除「${source.name}」以及它已同步的全部内容。",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TvText.Body
                        )
                    }
                }

                // 危险提示条
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp).background(
                        AppColors.Danger.copy(alpha = 0.08f),
                        Radius.Md
                    ).border(1.dp, AppColors.Danger.copy(alpha = 0.25f), Radius.Md).padding(16.dp, 14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "• 已同步的 ${if (itemCount > 0) "$itemCount 部影片" else "内容"} 将被永久删除",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.Warn
                        )
                        Text(
                            text = "• 此操作不可撤销 — 服务器本身不受影响",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.Warn
                        )
                    }
                }

                // 按钮区：和表单弹窗一样，只留一条顶部弱分隔线，不再给胶囊套一圈直角框
                Row(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val inset = 28.dp.toPx()
                            drawLine(
                                color = TvText.Hairline,
                                start = Offset(inset, 0f),
                                end = Offset(size.width - inset, 0f),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        .padding(horizontal = 28.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvPillButton(
                        text = "取消",
                        primary = false,
                        size = TvButtonSize.Lg,
                        modifier = Modifier.focusRequester(cancelRequester),
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(16.dp))
                    // 危险按钮：红色 PillButton 变体
                    var delFocused by remember { mutableStateOf(false) }
                    Box(
                        Modifier
                            .clip(Radius.Md)
                            .background(
                                if (delFocused) Color.White else AppColors.Danger
                            )
                            .tvFocusRing(delFocused)
                            .onFocusChanged { delFocused = it.isFocused }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onConfirm
                            )
                            // 与左边「取消」那颗 TvButtonSize.Lg 同一套内边距，两颗按钮等高
                            .padding(horizontal = 26.dp, vertical = 13.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = null,
                                tint = if (delFocused) AppColors.Danger else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "确认删除",
                                color = if (delFocused) AppColors.Danger else Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    // 默认焦点落到"取消"按钮 —— 防止遥控器默认聚焦红色按钮导致误触。
    // 先把焦点收进遮罩这一层再交给取消键：跳过中间那帧会让 requestFocus 找不到挂载点。
    LaunchedEffect(Unit) {
        runCatching { rootFocus.requestFocus() }
        kotlinx.coroutines.delay(140)
        runCatching { cancelRequester.requestFocus() }
    }
}
