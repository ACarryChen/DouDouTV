package com.chen.doudoutv.ui.sources

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chen.doudoutv.data.model.SourceEntity
import com.chen.doudoutv.data.model.SourceKind
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.components.AppButton
import com.chen.doudoutv.ui.components.AppButtonVariant
import com.chen.doudoutv.ui.components.GlassBarClearance
import com.chen.doudoutv.ui.components.LocalEffect
import com.chen.doudoutv.ui.components.PhoneEffect
import com.chen.doudoutv.ui.components.appCardSurface
import com.chen.doudoutv.ui.components.drawTiltSheen
import com.chen.doudoutv.ui.components.glassChipBorder
import com.chen.doudoutv.ui.components.glassChipContainer
import com.chen.doudoutv.ui.components.phoneGlass
import com.chen.doudoutv.ui.components.rememberTiltState
import com.chen.doudoutv.ui.components.tiltGesture
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Edge
import com.chen.doudoutv.ui.theme.Motion
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.themeBackdrop

/**
 * 手机端来源管理：一级页是三类媒体入口，二级页只维护对应类型的来源。
 * 添加来源放在二级页，删除等高风险操作仍收进 ⋯ 菜单并二次确认。
 */
@Composable
fun SourcesScreen(vm: LibraryViewModel, isTv: Boolean = false) {
    val sources by vm.sources.collectAsStateWithLifecycle()
    var selectedKind by remember { mutableStateOf<SourceKind?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var addKind by remember { mutableStateOf(SourceKind.TVBOX) }
    var editing by remember { mutableStateOf<SourceEntity?>(null) }
    var deleting by remember { mutableStateOf<SourceEntity?>(null) }

    val activeHomeId = vm.effectiveHomeSourceId()

    val autoAdd by vm.autoAddSource.collectAsStateWithLifecycle()
    LaunchedEffect(autoAdd) {
        if (autoAdd) {
            selectedKind = SourceKind.LIVE
            addKind = SourceKind.LIVE
            showAdd = true
            vm.consumeAutoAddSource()
        }
    }

    BackHandler(enabled = selectedKind != null) { selectedKind = null }

    Scaffold(containerColor = AppColors.Bg) { padding ->
        Box(Modifier.fillMaxSize().themeBackdrop().padding(padding)) {
            AnimatedContent(
                targetState = selectedKind,
                transitionSpec = {
                    if (targetState != null) {
                        (slideInHorizontally(tween(Motion.SLOW, easing = Motion.Ease)) { it / 5 } +
                            fadeIn(tween(Motion.SLOW))) togetherWith
                            (slideOutHorizontally(tween(Motion.SLOW, easing = Motion.Ease)) { -it / 8 } +
                                fadeOut(tween(Motion.BASE)))
                    } else {
                        (slideInHorizontally(tween(Motion.SLOW, easing = Motion.Ease)) { -it / 5 } +
                            fadeIn(tween(Motion.SLOW))) togetherWith
                            (slideOutHorizontally(tween(Motion.SLOW, easing = Motion.Ease)) { it / 8 } +
                                fadeOut(tween(Motion.BASE)))
                    }
                },
                label = "sources_page",
                modifier = Modifier.fillMaxSize()
            ) { kind ->
                if (kind == null) {
                    SourcesRoot(onOpen = { selectedKind = it })
                } else {
                    KindSourcesPage(
                        vm = vm,
                        kind = kind,
                        sources = sources.filter { it.kind == kind },
                        activeHomeId = activeHomeId,
                        onBack = { selectedKind = null },
                        onAdd = {
                            addKind = kind
                            showAdd = true
                        },
                        onEdit = { editing = it },
                        onDelete = { deleting = it }
                    )
                }
            }
        }
    }

    if (showAdd) {
        SourceDialog(
            initial = null,
            initialKind = addKind,
            onDismiss = { showAdd = false },
            onConfirm = { name, kind, location, user, pass ->
                vm.addSource(name, kind, location, user, pass)
                showAdd = false
                selectedKind = kind
            }
        )
    }

    editing?.let { src ->
        SourceDialog(
            initial = src,
            onDismiss = { editing = null },
            onConfirm = { name, kind, location, user, pass ->
                vm.updateSource(src.id, name, kind, location, user, pass)
                editing = null
                if (kind != src.kind) selectedKind = kind
            }
        )
    }

    deleting?.let { src ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            modifier = Modifier.phoneGlass(AlertDialogDefaults.shape, dense = true),
            containerColor = if (LocalEffect.current == PhoneEffect.CLASSIC) AppColors.Surface else Color.Transparent,
            title = { Text("删除来源？", color = AppColors.TextPrimary) },
            text = {
                Text(
                    "将移除「${src.name}」以及它已同步的全部内容，此操作不可撤销。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextSecondary
                )
            },
            confirmButton = {
                AppButton(
                    text = "删除",
                    onClick = {
                        vm.removeSource(src)
                        deleting = null
                    },
                    variant = AppButtonVariant.Danger
                )
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text("取消", color = AppColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SourcesRoot(onOpen: (SourceKind) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp + GlassBarClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "root-head") {
            Text(
                "内容来源",
                style = MaterialTheme.typography.displaySmall,
                color = AppColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        items(SourceKind.entries, key = { "entry-${it.name}" }) { kind ->
            KindEntryCard(kind = kind, onClick = { onOpen(kind) })
        }

        item(key = "root-note") {
            Text(
                "轻触入口进入来源列表",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                color = AppColors.TextTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun KindEntryCard(
    kind: SourceKind,
    onClick: () -> Unit
) {
    val accent = kindAccent(kind)
    val light = AppColors.lightOn()
    val tilt = rememberTiltState()
    val shape = Radius.Lg

    Box(
        Modifier
            .fillMaxWidth()
            .tiltGesture(tilt)
            .graphicsLayer {
                rotationX = tilt.rx
                rotationY = tilt.ry
                cameraDistance = 16f * density
                transformOrigin = TransformOrigin(0.5f, 0.5f)
                scaleX = 1f + 0.012f * tilt.intensity
                scaleY = 1f + 0.012f * tilt.intensity
            }
            .phoneGlass(shape, Modifier.appCardSurface(shape), dense = true)
            .clip(shape)
            .drawBehind { drawAccentDecor(accent, light) }
            .clickable(onClick = onClick)
            .drawWithContent {
                drawContent()
                drawTiltSheen(tilt, accent, light)
            }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 92.dp)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val orbShape = RoundedCornerShape(15.dp)
            Box(
                Modifier
                    .size(48.dp)
                    .clip(orbShape)
                    .background(accent.copy(alpha = if (light) 0.12f else 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.26f), orbShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    kindIcon(kind),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(23.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    kindShort(kind),
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.6.sp),
                    color = accent,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    kindTitle(kind),
                    style = MaterialTheme.typography.titleMedium,
                    color = AppColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(AppColors.SurfaceHi.copy(alpha = 0.55f))
                    .border(1.dp, Edge.Hairline, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = AppColors.TextSecondary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun KindSourcesPage(
    vm: LibraryViewModel,
    kind: SourceKind,
    sources: List<SourceEntity>,
    activeHomeId: Long?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (SourceEntity) -> Unit,
    onDelete: (SourceEntity) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        // 返回栏固定在顶部，不跟随下方卡片列表滚动（与分类页同一布局口径）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 6.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(Radius.Md)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(Radius.Md)
                        .background(AppColors.SurfaceHi.copy(alpha = 0.6f))
                        .border(1.dp, Edge.Hairline, Radius.Md),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回来源入口",
                        tint = AppColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Text(
                kindTitle(kind),
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            AppButton(
                text = "添加",
                onClick = onAdd,
                variant = AppButtonVariant.Primary,
                shape = Radius.Md,
                icon = Icons.Filled.Add,
                iconSize = 17.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                textStyle = MaterialTheme.typography.labelMedium,
                minHeight = 44.dp
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp + GlassBarClearance),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (sources.isEmpty()) {
                item(key = "kind-empty-${kind.name}") {
                    KindEmptyHint(kind)
                }
            } else {
                items(sources, key = { "${kind.name}-${it.id}" }) { src ->
                    SourceCard(
                        vm = vm,
                        source = src,
                        isActiveHome = src.id == activeHomeId,
                        busy = vm.isSourceSyncing(src.id),
                        onSync = { vm.scanOne(src) },
                        onRelogin = { vm.reloginEmby(src) },
                        onEdit = { onEdit(src) },
                        onToggle = { vm.toggleSourceEnabled(src) },
                        onDelete = { onDelete(src) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KindEmptyHint(kind: SourceKind) {
    val accent = kindAccent(kind)
    val orbShape = RoundedCornerShape(15.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .phoneGlass(Radius.Lg, Modifier.appCardSurface(Radius.Lg), dense = true)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(orbShape)
                .background(accent.copy(alpha = 0.12f))
                .border(1.dp, accent.copy(alpha = 0.24f), orbShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(kindIcon(kind), contentDescription = null, tint = accent, modifier = Modifier.size(23.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "还没有来源",
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            kindEmptyDesc(kind),
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SourceCard(
    vm: LibraryViewModel,
    source: SourceEntity,
    isActiveHome: Boolean,
    busy: Boolean,
    onSync: () -> Unit,
    onRelogin: () -> Unit,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val count = vm.sourceCounts[source.id]
    val lastSync = vm.lastSyncOf(source.id)
    val accent = kindAccent(source.kind)
    val light = AppColors.lightOn()
    val tilt = rememberTiltState()
    val shape = Radius.Lg
    val status = sourceStatus(source)
    val enabledAlpha = if (source.enabled) 1f else 0.62f

    Box(
        Modifier
            .fillMaxWidth()
            .tiltGesture(tilt)
            .graphicsLayer {
                rotationX = tilt.rx
                rotationY = tilt.ry
                cameraDistance = 16f * density
                transformOrigin = TransformOrigin(0.5f, 0.5f)
                scaleX = 1f + 0.012f * tilt.intensity
                scaleY = 1f + 0.012f * tilt.intensity
                alpha = enabledAlpha
            }
            .phoneGlass(shape, Modifier.appCardSurface(shape), dense = true)
            .clip(shape)
            .drawBehind { drawAccentDecor(accent, light) }
            .drawWithContent {
                drawContent()
                drawTiltSheen(tilt, accent, light)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(Radius.Sm)
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.26f), Radius.Sm)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        kindShort(source.kind),
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp),
                        color = accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.weight(1f))
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = accent
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(status.color))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        status.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (source.enabled) status.color else AppColors.TextTertiary
                    )
                }
                Spacer(Modifier.width(2.dp))
                Box {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable { menuOpen = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = "更多操作",
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = if (LocalEffect.current == PhoneEffect.CLASSIC) Modifier
                        else Modifier.phoneGlass(Radius.Md, dense = true),
                        containerColor = if (LocalEffect.current == PhoneEffect.CLASSIC) AppColors.SurfaceHi
                        else Color.Transparent
                    ) {
                        DropdownMenuItem(
                            text = { Text("编辑配置", color = AppColors.TextPrimary) },
                            leadingIcon = {
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuOpen = false
                                onEdit()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                val isDisabled = busy || vm.scanning
                                val label = when {
                                    isDisabled -> "正在同步，请稍候"
                                    source.kind == SourceKind.EMBY && source.token.isBlank() -> "重新登录"
                                    else -> "立即同步"
                                }
                                Text(
                                    text = label,
                                    color = if (isDisabled) AppColors.TextTertiary else AppColors.TextPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (busy || vm.scanning) Icons.Filled.Sync
                                    else if (source.kind == SourceKind.EMBY && source.token.isBlank()) Icons.Filled.Refresh
                                    else Icons.Filled.Sync,
                                    contentDescription = null,
                                    tint = if (busy || vm.scanning) AppColors.TextTertiary else AppColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = !busy && !vm.scanning,
                            onClick = {
                                menuOpen = false
                                if (source.kind == SourceKind.EMBY && source.token.isBlank()) onRelogin()
                                else onSync()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("删除来源", color = AppColors.Danger) },
                            leadingIcon = {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = AppColors.Danger, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuOpen = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                source.name,
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                source.location,
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Edge.Hairline))
            Spacer(Modifier.height(8.dp))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (source.kind == SourceKind.LIVE) {
                    Text(
                        "实时频道",
                        style = MaterialTheme.typography.labelMedium,
                        color = AppColors.TextSecondary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                        Text(
                            (count ?: 0).toString(),
                            style = MaterialTheme.typography.titleLarge,
                            color = AppColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "部影片",
                            style = MaterialTheme.typography.labelSmall,
                            color = AppColors.TextTertiary,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (source.kind == SourceKind.LIVE) "无需同步"
                    else if (lastSync <= 0L) "未同步"
                    else "${relativeTime(lastSync)}同步",
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.TextTertiary,
                    maxLines = 1
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val badge = sourceBadge(source, isActiveHome)
                Box(
                    Modifier
                        .clip(Radius.Sm)
                        .background(badge.bg)
                        .border(1.dp, badge.edge, Radius.Sm)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        badge.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = badge.fg,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.weight(1f))
                Switch(
                    checked = source.enabled,
                    onCheckedChange = { onToggle() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = AppColors.Brand,
                        uncheckedTrackColor = AppColors.SurfaceHi
                    )
                )
            }
        }
    }
}

private data class SourceStatus(val label: String, val color: Color)

private fun sourceStatus(source: SourceEntity): SourceStatus = when {
    !source.enabled -> SourceStatus("已停用", AppColors.TextTertiary)
    source.kind == SourceKind.EMBY && source.token.isBlank() -> SourceStatus("登录失效", AppColors.Warn)
    else -> SourceStatus("已连接", AppColors.Ok)
}

private data class SourceBadge(
    val label: String,
    val fg: Color,
    val bg: Color,
    val edge: Color
)

@Composable
private fun sourceBadge(source: SourceEntity, isActiveHome: Boolean): SourceBadge = when {
    !source.enabled -> SourceBadge(
        "未启用",
        AppColors.TextTertiary,
        AppColors.SurfaceHi.copy(alpha = 0.5f),
        Edge.Hairline
    )
    isActiveHome -> SourceBadge(
        "使用中",
        AppColors.BrandInk,
        AppColors.Brand.copy(alpha = 0.16f),
        AppColors.Brand.copy(alpha = 0.26f)
    )
    source.kind == SourceKind.EMBY && source.token.isBlank() -> SourceBadge(
        "需重新登录",
        AppColors.Warn,
        AppColors.Warn.copy(alpha = 0.14f),
        AppColors.Warn.copy(alpha = 0.26f)
    )
    else -> SourceBadge(
        "已启用",
        AppColors.TextSecondary,
        AppColors.SurfaceHi.copy(alpha = 0.5f),
        Edge.Hairline
    )
}

private fun relativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    if (diff < 0) return "刚刚"
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天前"
        else -> "${minutes / (60 * 24 * 30)} 个月前"
    }
}

@Composable
private fun kindAccent(kind: SourceKind): Color = when (kind) {
    SourceKind.EMBY -> AppColors.BrandInk
    SourceKind.TVBOX -> if (AppColors.lightOn()) Color(0xFF0B7285) else Color(0xFF22D3EE)
    SourceKind.LIVE -> if (AppColors.lightOn()) Color(0xFF17703A) else AppColors.Ok
}

private fun kindIcon(kind: SourceKind): ImageVector = when (kind) {
    SourceKind.EMBY -> Icons.Filled.Movie
    SourceKind.TVBOX -> Icons.Filled.Tv
    SourceKind.LIVE -> Icons.Filled.LiveTv
}

private fun kindShort(kind: SourceKind): String = when (kind) {
    SourceKind.EMBY -> "EMBY"
    SourceKind.TVBOX -> "TVBOX"
    SourceKind.LIVE -> "LIVE"
}

private fun kindTitle(kind: SourceKind): String = when (kind) {
    SourceKind.EMBY -> "Emby 媒体服务器"
    SourceKind.TVBOX -> "TVBox 接口"
    SourceKind.LIVE -> "直播源"
}

private fun kindEmptyDesc(kind: SourceKind): String = when (kind) {
    SourceKind.EMBY -> "填写服务器地址与账号密码，登录后自动同步影库"
    SourceKind.TVBOX -> "填写 TVBox 接口地址，保存后即可在首页聚合点播"
    SourceKind.LIVE -> "填写 m3u8 / txt / json 频道列表地址，保存后直播页直接可用"
}

private fun DrawScope.drawAccentDecor(accent: Color, light: Boolean) {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = if (light) 0.10f else 0.13f), Color.Transparent),
            center = Offset(w * 0.08f, h * 0.06f),
            radius = w * 0.66f
        )
    )
}

@Composable
private fun SourceDialog(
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

    val trimmedName = name.trim()
    val trimmedLoc = location.trim()
    val canSubmit = trimmedName.isNotBlank() && trimmedLoc.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.phoneGlass(Radius.Lg, dense = true),
        containerColor = if (LocalEffect.current == PhoneEffect.CLASSIC) AppColors.Surface else Color.Transparent,
        shape = Radius.Lg,
        title = {
            Text(
                if (initial == null) "添加视频来源" else "编辑视频来源",
                color = AppColors.TextPrimary,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {

                Text(
                    "来源类型",
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.TextSecondary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val glassForm = LocalEffect.current != PhoneEffect.CLASSIC
                    val typeOptions = listOf(
                        SourceKind.TVBOX to "TVBox 接口",
                        SourceKind.EMBY to "Emby",
                        SourceKind.LIVE to "直播源"
                    )
                    typeOptions.forEach { (kindValue, typeLabel) ->
                        val selected = kind == kindValue
                        FilterChip(
                            selected = selected,
                            onClick = { kind = kindValue },
                            label = { Text(typeLabel, fontSize = 13.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AppColors.Brand,
                                selectedLabelColor = AppColors.OnBrand,
                                containerColor = if (glassForm) glassChipContainer() else AppColors.SurfaceHi,
                                labelColor = AppColors.TextSecondary
                            ),
                            border = if (glassForm) {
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

                Spacer(Modifier.height(2.dp))

                MobileFormField(
                    label = "来源名称",
                    value = name,
                    placeholder = if (kind == SourceKind.EMBY) "例如：我的 NAS 影库" else if (kind == SourceKind.TVBOX) "例如：主线路" else "例如：凤凰直播",
                    onValueChange = { name = it },
                    imeAction = ImeAction.Next
                )

                when (kind) {
                    SourceKind.EMBY -> {
                        MobileFormField(
                            label = "服务器地址",
                            value = location,
                            placeholder = "https://emby.example.com",
                            onValueChange = { location = it },
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next
                        )
                        MobileFormField(
                            label = "用户名",
                            value = username,
                            placeholder = "admin",
                            onValueChange = { username = it },
                            imeAction = ImeAction.Next
                        )
                        MobileFormField(
                            label = "密码",
                            value = password,
                            placeholder = "••••••••",
                            isPassword = true,
                            onValueChange = { password = it },
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        )
                        Text(
                            "添加时会自动登录并保存会话，下次启动无需重新输入密码",
                            style = MaterialTheme.typography.labelSmall,
                            color = AppColors.TextTertiary
                        )
                    }

                    SourceKind.TVBOX -> {
                        MobileFormField(
                            label = "TVBox 配置地址",
                            value = location,
                            placeholder = "https://example.com/tvbox.json",
                            onValueChange = { location = it },
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done
                        )
                    }

                    SourceKind.LIVE -> {
                        MobileFormField(
                            label = "直播源地址",
                            value = location,
                            placeholder = "https://…/live.m3u8 或 .txt 或 .json",
                            onValueChange = { location = it },
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done
                        )
                    }
                }
            }
        },
        confirmButton = {
            AppButton(
                text = if (initial == null) "添加来源" else "保存",
                onClick = {
                    if (canSubmit) {
                        onConfirm(
                            trimmedName, kind, trimmedLoc,
                            if (kind == SourceKind.EMBY) username.trim() else "",
                            if (kind == SourceKind.EMBY) password else ""
                        )
                    }
                },
                enabled = canSubmit,
                variant = AppButtonVariant.Primary,
                shape = Radius.Md,
                textStyle = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = AppColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun MobileFormField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    isPassword: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    hint: String? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.TextSecondary
                )
            },
            placeholder = {
                Text(
                    placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextTertiary
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = 15.sp,
                color = AppColors.TextPrimary
            ),
            shape = Radius.Md,
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = AppColors.Bg,
                focusedContainerColor = AppColors.Bg,
                unfocusedBorderColor = AppColors.SurfaceHi,
                focusedBorderColor = AppColors.Brand,
                cursorColor = AppColors.Brand,
                focusedTextColor = AppColors.TextPrimary,
                unfocusedTextColor = AppColors.TextPrimary
            )
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.TextTertiary
            )
        }
    }
}
