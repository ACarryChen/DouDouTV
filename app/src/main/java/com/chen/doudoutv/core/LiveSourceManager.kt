package com.chen.doudoutv.core

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius

/**
 * 直播源管理 Dialog（TV + 手机两端共用）。
 * Hero 右侧文本 / 手机端「来源」入口 → 点这里弹出。
 *
 * 配色完全跟随 AppColors 主题 token（自动亮/暗模式切换）：
 *   - 容器 SurfaceHi / Surface
 *   - 文字  Title / Meta / Muted
 *   - 边框  Hairline
 */
@Composable
fun LiveSourceManagerDialog(
    context: Context,
    isTv: Boolean,
    onDismiss: () -> Unit,
    onSourceChanged: () -> Unit,
    // 来源页录入的 LIVE 来源（只读展示，删除在来源页管理）；手机/TV 直播页调用时传入
    extraSources: List<LiveSourcePrefs.LiveSource> = emptyList()
) {
    var current by remember { mutableStateOf(LiveSourcePrefs.current(context)) }
    var tvBoxUrl by remember { mutableStateOf(LiveSourcePrefs.tvBoxLiveUrl(context)) }
    var customs by remember { mutableStateOf(LiveSourcePrefs.customSources(context)) }
    var showAdd by remember { mutableStateOf(false) }

    val title = if (showAdd) "添加自定义直播源" else "直播源管理"

    // TV 端 55%（限制 560~880dp），手机端 80%（限制 320~460dp）
    val configuration = LocalConfiguration.current
    val dialogWidth = if (isTv) {
        (configuration.screenWidthDp.dp * 0.55f).coerceIn(560.dp, 880.dp)
    } else {
        (configuration.screenWidthDp.dp * 0.80f).coerceIn(320.dp, 460.dp)
    }

    val focusRequester = remember { FocusRequester() }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(dialogWidth)
                .clip(Radius.Lg)
                .background(AppColors.SurfaceHi)
                .border(1.dp, AppColors.Hairline, Radius.Lg)
                .focusable()
                .focusRequester(focusRequester)
                .padding(22.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // 标题 + 关闭
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = AppColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight(700))
                    Spacer(Modifier.weight(1f))
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeFocused by closeInteraction.collectIsFocusedAsState()
                    Box(
                        Modifier.size(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (closeFocused) AppColors.SurfaceRaise else androidx.compose.ui.graphics.Color.Transparent)
                            .border(
                                1.dp,
                                if (closeFocused) AppColors.Focus else AppColors.Hairline,
                                RoundedCornerShape(50)
                            )
                            .focusable(interactionSource = closeInteraction)
                            .clickable {
                                if (showAdd) showAdd = false else onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (showAdd) "←" else "✕", color = AppColors.TextSecondary, fontSize = 18.sp)
                    }
                }

                if (!showAdd) {
                    // 当前使用
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("当前使用", color = AppColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight(600), letterSpacing = 1.3.sp)
                        SourceItemRow(
                            name = current.name.ifBlank { "(未配置)" },
                            url = current.url.ifBlank { "点击下方添加" },
                            selected = true, tvBox = current.fromTvBox, onClick = {}
                        )
                    }

                    // 来源页录入的直播源（显式配置，排在自动发现之前）
                    if (extraSources.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("来源页直播源", color = AppColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight(600), letterSpacing = 1.3.sp)
                            extraSources.forEach { src ->
                                SourceItemRow(
                                    name = src.name, url = src.url,
                                    selected = current.url == src.url, tvBox = false,
                                    onClick = {
                                        LiveSourcePrefs.saveCurrent(context, src.name, src.url)
                                        current = LiveSourcePrefs.current(context)
                                        onSourceChanged()
                                    }
                                )
                            }
                        }
                    }

                    // TVBox 自动发现
                    if (tvBoxUrl.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("TVBox 配置提供", color = AppColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight(600), letterSpacing = 1.3.sp)
                            SourceItemRow(
                                name = "TVBox 直播",
                                url = tvBoxUrl,
                                selected = current.url == tvBoxUrl,
                                tvBox = true,
                                onClick = {
                                    LiveSourcePrefs.saveCurrent(context, "TVBox 直播", tvBoxUrl)
                                    current = LiveSourcePrefs.current(context)
                                    onSourceChanged()
                                }
                            )
                        }
                    }

                    // 自定义源列表
                    if (customs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("自定义源", color = AppColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight(600), letterSpacing = 1.3.sp)
                            customs.forEachIndexed { idx, src ->
                                SourceItemRow(
                                    name = src.name, url = src.url,
                                    selected = current.url == src.url, tvBox = false,
                                    onClick = {
                                        LiveSourcePrefs.saveCurrent(context, src.name, src.url)
                                        current = LiveSourcePrefs.current(context)
                                        onSourceChanged()
                                    },
                                    onDelete = {
                                        val updated = customs.toMutableList().apply { removeAt(idx) }
                                        LiveSourcePrefs.saveCustomSources(context, updated)
                                        customs = updated
                                        if (current.url == src.url) {
                                            val fallback = LiveSourcePrefs.tvBoxLiveUrl(context)
                                            if (fallback.isNotBlank()) {
                                                LiveSourcePrefs.saveCurrent(context, "TVBox 直播", fallback)
                                            } else {
                                                LiveSourcePrefs.saveCurrent(context, "", "")
                                            }
                                            current = LiveSourcePrefs.current(context)
                                            onSourceChanged()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // 添加按钮
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(Radius.Md)
                            .background(AppColors.Surface)
                            .border(1.dp, AppColors.Hairline, Radius.Md)
                            .clickable { showAdd = true }
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("＋ 添加直播源", color = AppColors.Brand, fontSize = 14.sp, fontWeight = FontWeight(600))
                    }

                    Text(
                        "支持 m3u8 / txt / json 远程链接，FongMi LiveApi 自动解析",
                        color = AppColors.TextTertiary, fontSize = 11.sp
                    )
                } else {
                    AddSourceForm(
                        onCancel = { showAdd = false },
                        onSave = { name, url ->
                            val updated = customs.toMutableList().apply {
                                add(LiveSourcePrefs.LiveSource(name = name, url = url))
                            }
                            LiveSourcePrefs.saveCustomSources(context, updated)
                            LiveSourcePrefs.saveCurrent(context, name, url)
                            customs = updated
                            current = LiveSourcePrefs.current(context)
                            showAdd = false
                            onSourceChanged()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceItemRow(
    name: String,
    url: String,
    selected: Boolean,
    tvBox: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val bg = when {
        selected -> AppColors.Brand.copy(alpha = 0.12f)
        focused -> AppColors.SurfaceRaise
        else -> AppColors.Surface
    }
    val border = when {
        selected -> AppColors.Brand.copy(alpha = 0.45f)
        focused -> AppColors.Focus
        else -> AppColors.Hairline
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clip(Radius.Md)
            .background(bg)
            .border(1.dp, border, Radius.Md)
            .focusable(interactionSource = interaction)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, color = AppColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight(600))
                    if (tvBox) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(4.dp))
                                .background(AppColors.Ok.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text("TVBox", color = AppColors.Ok, fontSize = 10.sp, fontWeight = FontWeight(600))
                        }
                    }
                    if (selected) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(4.dp))
                                .background(AppColors.Brand.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text("使用中", color = AppColors.Brand, fontSize = 10.sp, fontWeight = FontWeight(600))
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(url, color = AppColors.TextSecondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onDelete != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable { onDelete() }.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("删除", color = AppColors.TextTertiary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun AddSourceForm(onCancel: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text("名称", color = AppColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight(500))
            Spacer(Modifier.height(4.dp))
            TextField(
                value = name, onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth().clip(Radius.Md),
                placeholder = { Text("如：凤凰直播") },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = AppColors.Surface,
                    unfocusedContainerColor = AppColors.Surface,
                    focusedIndicatorColor = AppColors.Brand,
                    unfocusedIndicatorColor = AppColors.Hairline,
                    cursorColor = AppColors.Brand
                )
            )
        }
        Column {
            Text("URL", color = AppColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight(500))
            Spacer(Modifier.height(4.dp))
            TextField(
                value = url, onValueChange = { url = it; urlError = false },
                modifier = Modifier.fillMaxWidth().clip(Radius.Md),
                placeholder = { Text("https://.../live.m3u8 或 .txt 或 .json") },
                singleLine = true,
                isError = urlError,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = AppColors.Surface,
                    unfocusedContainerColor = AppColors.Surface,
                    focusedIndicatorColor = AppColors.Brand,
                    unfocusedIndicatorColor = AppColors.Hairline,
                    errorIndicatorColor = AppColors.Danger,
                    cursorColor = AppColors.Brand
                )
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val cancelInteraction = remember { MutableInteractionSource() }
            val cancelFocused by cancelInteraction.collectIsFocusedAsState()
            Box(
                Modifier.weight(1f).clip(Radius.Md)
                    .background(if (cancelFocused) AppColors.SurfaceRaise else AppColors.Surface)
                    .border(1.dp, AppColors.Hairline, Radius.Md)
                    .focusable(interactionSource = cancelInteraction)
                    .clickable { onCancel() }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) { Text("取消", color = AppColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight(500)) }

            val saveInteraction = remember { MutableInteractionSource() }
            val saveFocused by saveInteraction.collectIsFocusedAsState()
            Box(
                Modifier.weight(1f).clip(Radius.Md)
                    .background(if (saveFocused) AppColors.Brand.copy(alpha = 0.85f) else AppColors.Brand)
                    .focusable(interactionSource = saveInteraction)
                    .clickable {
                        if (url.isBlank() || !url.startsWith("http", true)) { urlError = true; return@clickable }
                        onSave(name.ifBlank { "自定义源" }, url.trim())
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) { Text("保存", color = AppColors.OnBrand, fontSize = 14.sp, fontWeight = FontWeight(600)) }
        }
    }
}
