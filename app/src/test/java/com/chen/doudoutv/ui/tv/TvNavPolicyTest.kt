package com.chen.doudoutv.ui.tv

import com.chen.doudoutv.ui.tv.nf.NfTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 电视端返回键的行为约定。
 *
 * 这段逻辑以前混在 TvApp 的 Composable 里，只能靠遥控器一遍遍试：
 * 藏了首页该退到哪、从「我的」切回「分类」该退几层、重建后负 id 怎么接回真实条目。
 * 现在它是纯函数，这些规则可以按输入输出直接钉住。
 */
class TvNavPolicyTest {

    private val noHidden = emptySet<String>()
    private val order = listOf("Live", "Home", "Browse", "Mine")

    @Test
    fun `home is the root while it is visible`() {
        assertEquals(TvRoute.Home, TvNavPolicy.rootRoute(noHidden, order))
    }

    @Test
    fun `root falls back to the first visible tab when home is hidden`() {
        assertEquals(TvRoute.Live, TvNavPolicy.rootRoute(setOf("Home"), order))
        assertEquals(TvRoute.Browse, TvNavPolicy.rootRoute(setOf("Home", "Live"), order))
    }

    @Test
    fun `everything hidden still leaves a valid root`() {
        val all = setOf("Home", "Live", "Browse", "Mine", "Search")
        assertEquals(TvRoute.Home, TvNavPolicy.rootRoute(all, order))
    }

    @Test
    fun `pressing the root tab clears history`() {
        val current = listOf<TvRoute>(TvRoute.Home, TvRoute.Browse)
        assertEquals(
            listOf<TvRoute>(TvRoute.Home),
            TvNavPolicy.tabStack(current, TvRoute.Home, TvRoute.Home, noHidden)
        )
    }

    @Test
    fun `switching back to a tab truncates to that layer`() {
        val current = listOf<TvRoute>(TvRoute.Home, TvRoute.Live, TvRoute.Browse)
        assertEquals(
            listOf<TvRoute>(TvRoute.Home, TvRoute.Live),
            TvNavPolicy.tabStack(current, TvRoute.Live, TvRoute.Home, noHidden)
        )
    }

    @Test
    fun `tab history never grows past four layers`() {
        val current = listOf<TvRoute>(TvRoute.Home, TvRoute.Live, TvRoute.Browse, TvRoute.Mine)
        val out = TvNavPolicy.tabStack(current, TvRoute.Search, TvRoute.Home, noHidden)
        assertEquals(4, out.size)
        assertEquals(TvRoute.Home, out.first())
        assertEquals(TvRoute.Search, out.last())
    }

    @Test
    fun `hidden tab is dropped from the accumulated history`() {
        // 导航条本身不会给出被藏的 tab；这里守的是 reducer 的职责：
        // 已经被藏的页不能作为「返回落点」留在历史里。
        val current = listOf<TvRoute>(TvRoute.Home, TvRoute.Live, TvRoute.Browse)
        val out = TvNavPolicy.tabStack(current, TvRoute.Mine, TvRoute.Home, setOf("Live"))
        assertEquals(listOf<TvRoute>(TvRoute.Home, TvRoute.Browse, TvRoute.Mine), out)
        assertFalse(out.contains(TvRoute.Live))
    }

    @Test
    fun `detail pages are not tab history entries`() {
        val current = listOf<TvRoute>(TvRoute.Home, TvRoute.Detail(7))
        assertEquals(
            listOf<TvRoute>(TvRoute.Home, TvRoute.Browse),
            TvNavPolicy.tabStack(current, TvRoute.Browse, TvRoute.Home, noHidden)
        )
    }

    @Test
    fun `rebuild swaps placeholder detail id for the real one`() {
        val stored = listOf<TvRoute>(TvRoute.Home, TvRoute.Detail(-3))
        val out = TvNavPolicy.restorableStack(stored, TvRoute.Home, noHidden, 42L)
        assertEquals(TvRoute.Detail(42), out.last())
    }

    @Test
    fun `rebuild drops placeholder detail when nothing was resolved`() {
        val stored = listOf<TvRoute>(TvRoute.Home, TvRoute.Detail(-3))
        assertEquals(
            listOf<TvRoute>(TvRoute.Home),
            TvNavPolicy.restorableStack(stored, TvRoute.Home, noHidden, 0L)
        )
    }

    @Test
    fun `rebuild pins the new root and removes hidden tabs`() {
        val stored = listOf<TvRoute>(TvRoute.Live, TvRoute.Browse)
        val out = TvNavPolicy.restorableStack(stored, TvRoute.Home, setOf("Live"), 0L)
        assertEquals(listOf<TvRoute>(TvRoute.Home, TvRoute.Browse), out)
    }

    @Test
    fun `tab and route mapping round trips`() {
        assertEquals(TvRoute.Browse, TvNavPolicy.routeOf(NfTab.Browse))
        assertEquals(NfTab.Browse, TvNavPolicy.tabOf(TvRoute.Browse))
        assertNull(TvNavPolicy.tabOf(TvRoute.Detail(1)))
    }
}