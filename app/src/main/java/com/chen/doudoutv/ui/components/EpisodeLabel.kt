package com.chen.doudoutv.ui.components

import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind

/**
 * TVBox 的分集 title 就是播放源给的分集名（如 "[5.4GB]E01.mkv【xxx】"），
 * 展示时原样用，不再套 SxxExx；Emby 这类没有源分集名的才需要编号兜底。
 */
val MediaEntity.usesSourceEpisodeName: Boolean
    get() = kind == MediaKind.EPISODE && playSource.isNotBlank() && title.isNotBlank()

/** 分集在 UI 上的标签 */
fun MediaEntity.episodeLabel(): String = when {
    kind != MediaKind.EPISODE -> title
    usesSourceEpisodeName -> title
    season > 0 -> "S${season}E${episode}"
    episode > 0 -> "第 $episode 集"
    else -> title
}

/**
 * 按剧集名称排序（详情页升 / 降序按钮，双端共用）。
 *
 * 数字段按数值比较（"第 2 集" 排在 "第 10 集" 前面），纯字符串比会把
 * E2 排到 E10 后面；大小写不敏感。等名保持原相对顺序（sortedWith 稳定）。
 */
fun List<MediaEntity>.sortedByEpisodeName(ascending: Boolean): List<MediaEntity> {
    val cmp = Comparator<MediaEntity> { a, b -> naturalCompare(a.episodeLabel(), b.episodeLabel()) }
    return if (ascending) sortedWith(cmp) else sortedWith(cmp.reversed())
}

/** 自然序字符串比较：连续数字段整体按数值比，其余逐字符比（忽略大小写） */
private fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ie = i
            while (ie < a.length && a[ie].isDigit()) ie++
            var je = j
            while (je < b.length && b[je].isDigit()) je++
            // 去前导零后先比位数，再比字面（10 > 2 但 02 == 2）
            val na = a.substring(i, ie).trimStart('0')
            val nb = b.substring(j, je).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb)
            if (c != 0) return c
            i = ie
            j = je
        } else {
            val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (c != 0) return c
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

/**
 * 「继续观看」卡的主标题：分集行显示所属剧名（parentTitle 由查询层补），
 * 拿不到壳行时退回分集名，至少不至于空着。
 */
val MediaEntity.continueTitle: String
    get() = parentTitle.ifBlank { title }

/**
 * 在另一条播放源（网盘 / 线路）里找「同一集」。
 *
 * 先认季 + 集号：两个号都是从源分集名解析出来的，跨网盘最稳；
 * 号对不上（有的源整季都是 0）再认源分集原名。都对不上返回 null，
 * 由调用方回到第一集 —— 猜错一集比回到第一集更难被用户发现。
 */
fun matchEpisodeInSource(anchor: MediaEntity?, list: List<MediaEntity>): MediaEntity? {
    if (anchor == null || list.isEmpty()) return null
    val byNumber = if (anchor.episode > 0) {
        list.firstOrNull { it.season == anchor.season && it.episode == anchor.episode }
    } else null
    val byName = if (byNumber == null && anchor.title.isNotBlank()) {
        list.firstOrNull { it.title == anchor.title }
    } else null
    return byNumber ?: byName
}
