package com.chen.doudoutv.ui.tv

import com.chen.doudoutv.ui.tv.nf.NfTab

/**
 * 电视端导航栈的纯策略。
 *
 * 为什么单独抽出来：这段规则（根 tab、隐藏 tab 不进历史、栈最多四层、重建后把临时
 * 负 id 换成真实 id）是电视端点返回键最容易出错的地方，偏偏全部是纯逻辑。
 * 留在 TvApp 里就只能靠遥控器一遍遍试；搬出来以后可以按输入输出直接断言。
 *
 * 所有函数都不读 Prefs：隐藏项与顺序由调用方传入，测试里可以构造任意组合。
 */
internal object TvNavPolicy {

    /** 历史最多四层：tab 只有四颗，再多也退不出去 */
    const val TAB_HISTORY_MAX = 4

    /** 这条路由是不是一级 tab（详情 / 分类 / 来源 / 设置都不算） */
    fun isTabRoute(route: TvRoute): Boolean = when (route) {
        is TvRoute.Live, is TvRoute.Home, is TvRoute.Browse, is TvRoute.Mine, is TvRoute.Search -> true
        else -> false
    }

    /** 导航条的四颗 tab → 路由（Settings 是伪 tab，只供设置页挂槽位） */
    fun routeOf(tab: NfTab): TvRoute = when (tab) {
        NfTab.Live -> TvRoute.Live
        NfTab.Home -> TvRoute.Home
        NfTab.Browse -> TvRoute.Browse
        NfTab.Mine -> TvRoute.Mine
        NfTab.Search -> TvRoute.Search
        NfTab.Settings -> TvRoute.Settings
    }

    /** 路由 → 导航条 tab；详情 / 分类 / 来源没有 tab */
    fun tabOf(route: TvRoute): NfTab? = when (route) {
        is TvRoute.Live -> NfTab.Live
        is TvRoute.Home -> NfTab.Home
        is TvRoute.Browse -> NfTab.Browse
        is TvRoute.Mine -> NfTab.Mine
        is TvRoute.Search -> NfTab.Search
        is TvRoute.Settings -> NfTab.Settings
        else -> null
    }

    /**
     * 栈底根 tab：首页可见时是首页；首页被藏时回退到用户顺序里的第一颗可见 tab。
     * 全隐藏（持久化被清等异常）兜底回首页，保证永远有一个合法落点。
     */
    fun rootRoute(hidden: Set<String>, order: List<String>): TvRoute {
        if (NfTab.Home.name !in hidden) return TvRoute.Home
        val first = order.firstOrNull { it !in hidden } ?: return TvRoute.Home
        return when (first) {
            "Live" -> TvRoute.Live
            else -> routeOf(NfTab.valueOf(first))
        }
    }

    /**
     * 一级 tab 互切：点根 tab 回根；切到历史里已有的 tab 就截断到那一层；
     * 被藏的 tab 不留历史，返回键不会退进看不见的页。
     */
    fun tabStack(
        current: List<TvRoute>,
        route: TvRoute,
        root: TvRoute,
        hidden: Set<String>
    ): List<TvRoute> {
        if (route == root) return listOf(root)
        val history = current.filter { isTabRoute(it) && it != root && tabOf(it)?.name !in hidden }
        val at = history.indexOf(route)
        val next = if (at >= 0) history.take(at + 1) else history + route
        return listOf(root) + next.takeLast(TAB_HISTORY_MAX - 1)
    }

    /**
     * 重建后恢复栈：临时负 id 的详情页换成 [resolvedDetailId]，换不到就退回根；
     * 栈底对齐当前根 tab，被藏的 tab 一并剔除。
     */
    fun restorableStack(
        stored: List<TvRoute>,
        root: TvRoute,
        hidden: Set<String>,
        resolvedDetailId: Long
    ): List<TvRoute> {
        val top = stored.lastOrNull() as? TvRoute.Detail
        val base = when {
            top == null || top.mediaId >= 0 -> stored
            resolvedDetailId > 0 -> stored.dropLast(1) + TvRoute.Detail(resolvedDetailId)
            else -> listOf(root)
        }
        val rest = base.drop(1).filter {
            !isTabRoute(it) || (it != root && tabOf(it)?.name !in hidden)
        }
        return listOf(root) + rest
    }
}