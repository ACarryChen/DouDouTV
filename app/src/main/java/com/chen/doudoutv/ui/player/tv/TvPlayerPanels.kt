package com.chen.doudoutv.ui.player.tv

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.Tracks
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.ui.components.episodeLabel
import com.chen.doudoutv.ui.components.usesSourceEpisodeName
import com.chen.doudoutv.ui.detail.fmtIntroMs
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.tv.tvFocusRing
import kotlinx.coroutines.launch

// ---------- 面板数据 ----------

internal enum class TvPanelTab(val label: String) {
    EPISODE("选集"),
    SPEED("倍速"),
    SUBTITLE("字幕"),
    SUBTITLE_STYLE("字幕样式"),
    AUDIO("音轨")
}

internal data class TvTrack(
    val label: String,
    val type: Int,
    val group: Tracks.Group?,
    val trackIndex: Int,
    val selected: Boolean
)

// ---------- 进度层 ----------

@Composable
internal fun TvProgressBar(
    title: String,
    position: Long,
    duration: Long,
    playing: Boolean,
    buffering: String?,
    /** 进度条聚焦态：轨道挂 tvFocusRing 焦点描边，提示行换成步进按键说明 */
    seekMode: Boolean = false
) {
    val fraction = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.82f)
                )
            )
            .padding(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 34.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${fmtTime(position)} / ${fmtTime(duration)}",
                color = Color.White.copy(alpha = 0.86f),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // 进度轨道：已播部分高亮。轨道本体只有 4dp 高，挂不下焦点描边，
        // 包一层 20dp 的容器让 tvFocusRing（与全项目焦点环同一支白线）有落点；
        // 非聚焦态多出的 16dp 留白不显眼，视觉仍以 4dp 细轨为主。
        Box(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .then(if (seekMode) Modifier.tvFocusRing(true, radius = 10.dp) else Modifier),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(Radius.Pill)
                    .background(Color.White.copy(alpha = 0.26f))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(4.dp)
                        .clip(Radius.Pill)
                        .background(AppColors.Brand)
                )
            }
        }

        Text(
            // 缓冲提示优先占这一行：它旁边的进度条停着不动，配上「下载 X MB/s」才知道是在等数据、
            // 还是网速追不上码率。字体用主题品牌色，和进度条已播部分同一支色。
            text = buffering ?: when {
                seekMode -> "步进预览中 · OK 确认落点 · 返回取消"
                playing -> "播放中 · OK 暂停 · ↓ 功能 · ↑ 步进"
                else -> "已暂停 · OK 继续 · ↓ 功能 · ↑ 步进"
            },
            color = if (buffering != null) AppColors.Brand else Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (buffering != null) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// ---------- 功能面板 ----------

@Composable
internal fun TvFunctionPanel(
    tab: TvPanelTab?,
    speed: Float,
    tracks: List<TvTrack>,
    episodes: List<MediaEntity>,
    currentId: Long,
    epWindowStart: Int,
    subtitleBgAlpha: Float,
    subtitleTextSize: Float,
    hasEpisodes: Boolean,
    /** 「跳过片头|片尾」按钮显隐：剧集 + 全局开关开启 */
    skipVisible: Boolean,
    /** 已配置的片头时长（毫秒），0=未配置 */
    introMs: Long,
    /** 已配置的片尾提前量（毫秒），0=未配置；与片头都配置时按钮分上下两层 */
    outroMs: Long,
    /** FongMi 内核当前解码方式标签（经典内核传 null 不显示） */
    decodeLabel: String? = null,
    /** 「跳过片头|片尾」点击：弹两行设置选择框（不是二级标签） */
    onSkipClick: () -> Unit,
    onTabChange: (TvPanelTab) -> Unit,
    onSpeed: (Float) -> Unit,
    onTrack: (TvTrack) -> Unit,
    onEpisode: (MediaEntity) -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onEpisodeWindow: (Int) -> Unit,
    onSubtitleStyle: (bgAlpha: Float, textSize: Float) -> Unit
) {
    // tab 为 null = 工具栏只显示一级按钮。焦点规则：
    //   · 刚打开工具栏 → 行首第一颗；
    //   · 展开某个功能 → 焦点停在该按钮上；
    //   · 收起二级（返回 / 选完一项）→ 回到刚才那个按钮，而不是跳回行首。
    val tabFocus = remember { FocusRequester() }
    val rowFocus = remember { FocusRequester() }
    val firstChipFocus = remember { FocusRequester() }
    val lastChipFocus = remember { FocusRequester() }
    val firstTab = TvPanelTab.entries.first()
    var lastTab by remember { mutableStateOf<TvPanelTab?>(null) }
    // 焦点当前停在一级行第几颗（0 起）：行首按 ← 跳行尾、行尾按 → 跳行首用
    var focusedChip by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tab) {
        if (tab != null) lastTab = tab
        runCatching {
            if (tab != null || lastTab != null) tabFocus.requestFocus() else rowFocus.requestFocus()
        }
    }
    // 一级行参与焦点的按钮总数（软硬解标签不占焦点位）
    val chipCount =
        (if (hasEpisodes) 2 else 0) + (if (skipVisible) 1 else 0) + TvPanelTab.entries.size
    // 每颗按钮一个 bring-into-view 请求器：焦点移到屏幕外的按钮时把整行「抽屉式」滚出来
    val bringers = remember(chipCount) { List(chipCount) { BringIntoViewRequester() } }

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.88f),
                    1f to Color.Black.copy(alpha = 0.96f)
                )
            )
            .padding(start = 56.dp, end = 56.dp, top = 46.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 第一行：上一集 / 下一集 + 一级标签（倍速、字幕…），统一在同一行。
        // 按钮多到超出屏幕时整行横向滚动（焦点带出 = 抽屉滚出效果），
        // 行首按 ← 直接跳行尾、行尾按 → 直接跳行首，不用从头一下一下按过来。
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var chipIndex = -1
            /** 本行下一颗按钮的公共修饰：记录焦点位置 + 滚出屏幕时带出 + 首尾循环焦点器 */
            fun chipMod(): Modifier {
                chipIndex++
                val i = chipIndex
                return Modifier
                    .bringIntoViewRequester(bringers[i])
                    .onFocusChanged { st ->
                        if (st.isFocused) {
                            focusedChip = i
                            scope.launch { bringers[i].bringIntoView() }
                        }
                    }
                    .then(if (i == 0) Modifier.focusRequester(firstChipFocus) else Modifier)
                    .then(if (i == chipCount - 1) Modifier.focusRequester(lastChipFocus) else Modifier)
            }
            Row(
                Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key.nativeKeyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT ->
                                if (focusedChip <= 0) {
                                    runCatching { lastChipFocus.requestFocus() }
                                    true
                                } else false
                            KeyEvent.KEYCODE_DPAD_RIGHT ->
                                if (focusedChip >= chipCount - 1) {
                                    runCatching { firstChipFocus.requestFocus() }
                                    true
                                } else false
                            else -> false
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (hasEpisodes) {
                    val rowMod =
                        if (tab == null && lastTab == null) Modifier.focusRequester(rowFocus)
                        else Modifier
                    TvChip(
                        text = "上一集",
                        selected = false,
                        modifier = chipMod().then(rowMod),
                        onClick = onPrevEpisode
                    )
                    TvChip(
                        text = "下一集",
                        selected = false,
                        modifier = chipMod(),
                        onClick = onNextEpisode
                    )
                }
                TvPanelTab.entries.forEach { t ->
                    // 「跳过片头|片尾」：插在「倍速」前的直接执行按钮（弹设置选择框，不展开二级）。
                    // 片头 + 片尾都配置时分上下两层各带时间，总高与其他按钮一致。
                    if (skipVisible && t == TvPanelTab.SPEED) {
                        val (line1, line2) = when {
                            introMs > 0L && outroMs > 0L ->
                                "片头 ${fmtIntroMs(introMs)}" to "片尾 ${fmtIntroMs(outroMs)}"
                            introMs > 0L -> "片头 ${fmtIntroMs(introMs)}" to null
                            outroMs > 0L -> "片尾 ${fmtIntroMs(outroMs)}" to null
                            else -> "跳过片头|片尾" to null
                        }
                        TvChip(
                            text = line1,
                            text2 = line2,
                            selected = false,
                            modifier = chipMod(),
                            onClick = onSkipClick
                        )
                    }
                    val selected = t == tab
                    val focusModifier = when {
                        selected -> Modifier.focusRequester(tabFocus)
                        // 收起二级后焦点回到刚才那个功能按钮（不回行首）
                        tab == null && lastTab == t -> Modifier.focusRequester(tabFocus)
                        tab == null && lastTab == null && !hasEpisodes && t == firstTab ->
                            Modifier.focusRequester(rowFocus)
                        else -> Modifier
                    }
                    TvChip(
                        text = t.label,
                        selected = selected,
                        modifier = chipMod().then(focusModifier),
                        onClick = { onTabChange(t) }
                    )
                }
            }
            // 软硬解标签：FongMi 内核才显示，推到最右边（不参与滚动与焦点）
            decodeLabel?.let { label ->
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .background(Color.White.copy(alpha = 0.14f), Radius.Pill)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        label,
                        color = if (label.startsWith("硬")) Color.White.copy(alpha = 0.75f) else Color(0xFFF5B800),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 二级选项：只有确定展开了才画出来（未展开时给一行提示）
        // 二级选项（Column，字幕样式需要两行）：tab 为 null 时只留一行提示，
        // 等用户在一级按钮上按确定才展开对应内容。
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                null -> {
                    // 未展开二级时这里什么都不画：不占位、不写提示文字
                }

                TvPanelTab.SPEED -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvPlayerActivity.SPEEDS.forEach { v ->
                        TvChip(
                            text = fmtSpeed(v),
                            selected = kotlin.math.abs(v - speed) < 0.01f,
                            onClick = { onSpeed(v) }
                        )
                    }
                }

                TvPanelTab.SUBTITLE -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val texts = tracks.filter { it.type == C.TRACK_TYPE_TEXT }
                    if (texts.isEmpty()) {
                        TvHint("该视频没有内嵌字幕")
                    } else {
                        texts.forEach { tr ->
                            TvChip(
                                text = tr.label,
                                selected = tr.selected,
                                onClick = { onTrack(tr) }
                            )
                        }
                    }
                }

                TvPanelTab.SUBTITLE_STYLE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("字号", color = Color.White.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.labelMedium)
                        listOf(18f, 20f, 22f, 26f, 30f, 36f).forEach { s ->
                            TvChip(
                                text = "${s.toInt()}号",
                                selected = kotlin.math.abs(s - subtitleTextSize) < 0.01f,
                                onClick = { onSubtitleStyle(subtitleBgAlpha, s) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("背景", color = Color.White.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.labelMedium)
                        listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { a ->
                            TvChip(
                                text = "${(a * 100).toInt()}%",
                                selected = kotlin.math.abs(a - subtitleBgAlpha) < 0.01f,
                                onClick = { onSubtitleStyle(a, subtitleTextSize) }
                            )
                        }
                    }
                }

                TvPanelTab.AUDIO -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val audios = tracks.filter { it.type == C.TRACK_TYPE_AUDIO }
                    if (audios.isEmpty()) {
                        TvHint("该视频只有一条音轨")
                    } else {
                        audios.forEach { tr ->
                            TvChip(
                                text = tr.label,
                                selected = tr.selected,
                                onClick = { onTrack(tr) }
                            )
                        }
                    }
                }

                TvPanelTab.EPISODE -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (episodes.isEmpty()) {
                        TvHint("当前不是剧集，没有可选分集")
                    } else {
                        val lastStart = (episodes.size - EPISODE_WINDOW_SIZE).coerceAtLeast(0)
                        val start = epWindowStart.coerceIn(0, lastStart)
                        // 翻页胶囊放在两端，一屏永远只有 EPISODE_WINDOW_SIZE 颗集名胶囊：
                        // 这一行不滚动，多铺的胶囊会直接掉到屏幕外，遥控器按不到也看不见。
                        TvChip(text = "更早", selected = false, onClick = { onEpisodeWindow(-1) })
                        episodes.drop(start).take(EPISODE_WINDOW_SIZE).forEach { ep ->
                            TvChip(
                                text = ep.episodeLabel(),
                                selected = ep.id == currentId,
                                // 等宽分摊：胶囊文字是网盘原文件名，长短差几十倍，
                                // 用 weight 才不会出现一颗把同行其余挤出屏幕的情况
                                modifier = Modifier.weight(1f),
                                onClick = { onEpisode(ep) }
                            )
                        }
                        TvChip(text = "更新", selected = false, onClick = { onEpisodeWindow(1) })
                    }
                }
            }
        }
    }
}

/**
 * 「跳过片头」确认小面板（遥控器焦点）：改为当前位置 / 清除 / 取消。
 * 只在已配置时由「设片头」按钮弹出。
 */
@Composable
internal fun TvIntroConfirmDialog(
    introMs: Long,
    posMs: Long,
    onDismiss: () -> Unit,
    onUseCurrent: () -> Unit,
    onClear: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(640.dp)
                    .clip(Radius.Lg)
                    .background(Color.Black.copy(alpha = 0.92f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), Radius.Lg)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "跳过片头：已设置 ${fmtIntroMs(introMs)}（全剧生效）",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChip(
                        text = if (posMs > 0L) "改为当前位置 ${fmtIntroMs(posMs)}" else "改为当前位置",
                        selected = false,
                        modifier = Modifier.focusRequester(first),
                        onClick = onUseCurrent
                    )
                    TvChip(text = "清除", selected = false, onClick = onClear)
                    TvChip(text = "取消", selected = false, onClick = onDismiss)
                }
            }
        }
    }
}

/**
 * 「跳过片头|片尾」设置选择框（遥控器焦点）：两行两个按钮，
 * 上面「设置片头」、下面「设置片尾」，各走自己的设置 / 确认流程。
 */
@Composable
internal fun TvSkipSettingDialog(
    onIntro: () -> Unit,
    onOutro: () -> Unit,
    onDismiss: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(440.dp)
                    .clip(Radius.Lg)
                    .background(Color.Black.copy(alpha = 0.92f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), Radius.Lg)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "跳过片头 / 片尾",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChip(
                        text = "设置片头",
                        selected = false,
                        modifier = Modifier.fillMaxWidth().focusRequester(first),
                        onClick = onIntro
                    )
                    TvChip(
                        text = "设置片尾",
                        selected = false,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOutro
                    )
                }
            }
        }
    }
}

/**
 * 「跳过片尾」确认小面板（遥控器焦点）。
 * 用户已配置片尾绝对位置后再点"设置片尾"会弹此面板：
 * 改为当前位置 / 清除 / 取消。
 */
@Composable
internal fun TvOutroConfirmDialog(
    outroMs: Long,
    onDismiss: () -> Unit,
    onSetCurrent: () -> Unit,
    onClear: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(640.dp)
                    .clip(Radius.Lg)
                    .background(Color.Black.copy(alpha = 0.92f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), Radius.Lg)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "跳过片尾：已设置 ${fmtIntroMs(outroMs)}（全剧生效）",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvChip(
                        text = "改为当前位置",
                        selected = false,
                        modifier = Modifier.focusRequester(first),
                        onClick = onSetCurrent
                    )
                    TvChip(text = "清除", selected = false, onClick = onClear)
                    TvChip(text = "取消", selected = false, onClick = onDismiss)
                }
            }
        }
    }
}

@Composable
private fun TvHint(text: String) {
    Text(
        text,
        color = Color.White.copy(alpha = 0.62f),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@Composable
private fun TvChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    /**
     * 第二行文案：非空时按钮分上下两层显示（「片头 00:30 / 片尾 00:05」）。
     * 两行各按 12sp 行高排（2 × 12sp = 24sp），加上下 9dp 内边距后
     * 与单行（bodyLarge 行高 24sp + 同样内边距）总高一致，不撑高整行。
     */
    text2: String? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    Box(
        modifier
            .clip(Radius.Md)
            .background(
                when {
                    focused -> Color.White
                    selected -> AppColors.Brand
                    else -> Color.White.copy(alpha = 0.12f)
                }
            )
            .tvFocusRing(focused)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    (ev.key.nativeKeyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        ev.key.nativeKeyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    onClick()
                    true
                } else false
            }
            .padding(horizontal = 18.dp, vertical = 9.dp)
    ) {
        val color = when {
            focused -> Color.Black
            selected -> Color.White
            else -> Color.White.copy(alpha = 0.88f)
        }
        val weight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal
        if (text2 == null) {
            Text(
                text,
                color = color,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = weight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Column {
                Text(
                    text,
                    color = color,
                    style = MaterialTheme.typography.bodyLarge,
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    fontWeight = weight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text2,
                    color = color,
                    style = MaterialTheme.typography.bodyLarge,
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    fontWeight = weight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------- 工具 ----------

/**
 * 选集面板一屏的集数（奇数，当前集正好落中间）。
 * 电视一屏要同时装下这颗行 + 两端翻页胶囊，再多的胶囊就得到屏幕外了。
 */
internal const val EPISODE_WINDOW_SIZE = 7

internal fun displayTitle(item: MediaEntity): String = when {
    item.kind == com.chen.doudoutv.data.model.MediaKind.EPISODE && item.usesSourceEpisodeName ->
        item.title
    item.kind == com.chen.doudoutv.data.model.MediaKind.EPISODE && item.episode > 0 ->
        "${item.title}  S${item.season}E${item.episode}"
    else -> item.title
}

internal fun fmtSpeed(v: Float): String {
    val body = if (v == v.toInt().toFloat()) "${v.toInt()}" else "$v"
    return "${body}x"
}

internal fun fmtTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
