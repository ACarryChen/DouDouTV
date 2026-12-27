package com.chen.doudoutv.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.PrecomposeWindow
import com.chen.doudoutv.ui.ReturnSpot
import com.chen.doudoutv.ui.components.phoneGlass
import com.chen.doudoutv.ui.listState
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.themeBackdrop
import kotlinx.coroutines.launch

private val CategoryHeaderShape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
private val CategoryCountShape = RoundedCornerShape(14.dp)

/**
 * 聚合网盘搜索的资源列表页。
 * 某些聚合网盘源（觅盘/盘搜等）searchContent 返回 vodId=quark/xunlei 这类网盘类型入口，
 * 点详情 detailContent 返回空。这里调 categoryContent 拉真实影片列表。
 */
@Composable
fun CategoryListScreen(
    sourceId: Long,
    siteKey: String,
    typeId: String,
    typeName: String,
    onBack: () -> Unit,
    onOpenDetail: (TvBoxClient.Vod, onDone: () -> Unit) -> Unit,
    vm: LibraryViewModel
) {
    var items by remember { mutableStateOf<List<TvBoxClient.Vod>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // 正在入库转详情的条目 vodId：点击即时给该行 loading 反馈，落库完成（onDone）后解除
    var pendingVodId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // 返回详情页再重建时，LazyColumn 要站在离开时的位置，而不是每回都从顶部开始：
    // 同一个 sourceId + siteKey + typeId 三元组共用一份 ReturnSpot 记录，切到别的分类又切回来也保持
    val scrollKey = "phone_cat_${sourceId}_${siteKey}_${typeId}"
    val scrollState = ReturnSpot.listState(scrollKey, precompose = PrecomposeWindow.Phone)

    LaunchedEffect(sourceId, siteKey, typeId) {
        val (list, _) = vm.tvBoxCategory(sourceId, siteKey, typeId)
        if (list.isNotEmpty()) {
            items = list
        } else {
            error = vm.message ?: "暂无内容"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 与首页/来源/设置等页面统一走主题光晕背景（此前只在极光开关打开时才铺，
            // 关掉极光后本页退成纯色底，和其余页面明显不一致）
            .themeBackdrop()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(CategoryHeaderShape)
                .phoneGlass(CategoryHeaderShape, Modifier.background(AppColors.SurfaceHi), dense = true),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = AppColors.TextPrimary)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    text = typeName,
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = siteKeyToCloudName(siteKey),
                    fontSize = 12.sp, color = AppColors.TextSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            items?.let { list ->
                Text(
                    text = "共 ${list.size} 部",
                    fontSize = 12.sp, color = AppColors.TextSecondary,
                    modifier = Modifier
                        .padding(end = 16.dp)
                        .clip(CategoryCountShape)
                        .phoneGlass(CategoryCountShape, Modifier.background(AppColors.Surface), dense = true)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(AppColors.Hairline)
        )

        val current = items
        when {
            current == null && error == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.5.dp, color = AppColors.Brand, modifier = Modifier.size(28.dp))
                }
            }
            error != null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = error ?: "加载失败", color = AppColors.TextSecondary, fontSize = 14.sp)
                        Spacer(Modifier.height(12.dp))
                        androidx.compose.material3.TextButton(onClick = {
                            scope.launch {
                                items = null
                                val (list, _) = vm.tvBoxCategory(sourceId, siteKey, typeId)
                                items = list
                                error = if (list.isEmpty()) "暂无内容" else null
                            }
                        }) { Text("重试", color = AppColors.BrandInk) }
                    }
                }
            }
            current?.isEmpty() == true -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = "暂无内容", color = AppColors.TextSecondary, fontSize = 14.sp)
                }
            }
            else -> {
                val list = current ?: return@Column
                val stableList = remember(list) { list }  // 锁定列表引用，避免 LazyColumn measure 期间引用变
                LazyColumn(
                    state = scrollState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)
                ) {
                    items(stableList, key = { it.vodId }) { vod ->
                        CategoryRowItem(
                            vod = vod,
                            busy = pendingVodId == vod.vodId,
                            onClick = {
                                // 已有条目在入库时忽略后续点击，避免连点叠加多个插入流程
                                if (pendingVodId == null) {
                                    pendingVodId = vod.vodId
                                    onOpenDetail(vod) { pendingVodId = null }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun siteKeyToCloudName(siteKey: String): String {
    val s = siteKey.lowercase()
    return when {
        s.contains("quark") -> "夸克网盘"
        s.contains("xunlei") -> "迅雷网盘"
        s.contains("aliyundrive") || s.contains("alipan") -> "阿里云盘"
        s.contains("uc") -> "UC 网盘"
        s.contains("baidu") || s.contains("panbaidu") -> "百度网盘"
        s.contains("115") -> "115 网盘"
        s.contains("onedrive") -> "OneDrive"
        else -> siteKey
    }
}

@Composable
private fun CategoryRowItem(vod: TvBoxClient.Vod, busy: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // busy 时整列压暗：明确「这一条正在处理」，转圈放行尾不打乱文字排版
            Column(
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = if (busy) 0.45f else 1f }
            ) {
                Text(
                    text = vod.name,
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 21.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                val metaParts = buildList {
                    if (vod.score > 0) add("★ ${"%.1f".format(vod.score)}")
                    if (vod.year > 0) add(vod.year.toString())
                    if (vod.typeName.isNotBlank()) add(vod.typeName)
                    if (vod.actors.isNotBlank() && vod.actors.length <= 40) add(vod.actors)
                }
                if (metaParts.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        metaParts.forEachIndexed { i, part ->
                            if (i > 0) Text("·", fontSize = 12.sp, color = AppColors.Hairline.copy(alpha = 0.8f))
                            Text(
                                text = part, fontSize = 12.sp,
                                color = if (part.startsWith("★")) Color(0xFFFFB74D) else AppColors.TextSecondary,
                                fontWeight = if (part.startsWith("★")) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                if (vod.remarks.isNotBlank()) {
                    val remarkColor = when {
                        vod.remarks.contains("有效") || vod.remarks.contains("✅") -> Color(0xFF66BB6A)
                        vod.remarks.contains("即将") || vod.remarks.contains("⚠️") -> Color(0xFFFFB74D)
                        else -> AppColors.TextSecondary
                    }
                    Row(modifier = Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = vod.remarks, fontSize = 12.sp, color = remarkColor, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (busy) {
                // 入库进行中的行内反馈：与页面顶部加载转圈同款控件，按行缩小
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = AppColors.Brand,
                    modifier = Modifier
                        .padding(start = 12.dp)
                        .size(16.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(0.5.dp)
                .background(AppColors.Hairline.copy(alpha = 0.4f))
        )
    }
}
