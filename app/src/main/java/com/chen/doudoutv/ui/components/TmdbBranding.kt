package com.chen.doudoutv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.chen.doudoutv.R
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius

/** TMDB 品牌色 */
private val TmdbBlue = Color(0xFF01B4E4)

/**
 * TMDB 品牌与署名组件。
 *
 * 用于标注数据来自 TMDB，把图文组合抽成可复用组件，
 * 详情页与设置页共用，避免两处样式写岔。
 */

/** TMDB 官方矢量标识，白字压在品牌蓝底上。 */
@Composable
fun TmdbLogoBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(Radius.Sm)
            .background(TmdbBlue)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_tmdb_logo),
            contentDescription = "TMDB",
            modifier = Modifier.size(24.dp)
        )
    }
}

/** 详情页用的轻量署名行，文字压在海报渐变区上。 */
@Composable
fun TmdbCreditLine(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "数据来源：TMDB",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.58f),
            maxLines = 2
        )
    }
}

/**
 * 设置页用的完整免责声明块：徽章 + 中英文声明 + 数据来源说明。
 */
@Composable
fun TmdbDisclaimer(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TmdbLogoBadge()

        Text(
            text = "影片的海报、背景图、艺术字 Logo、评分、简介与演职员信息来自 TMDB，" +
                "仅用于个人本地展示，图片做本地缓存不二次分发。",
            style = MaterialTheme.typography.labelSmall,
            color = AppColors.TextSecondary
        )
    }
}
