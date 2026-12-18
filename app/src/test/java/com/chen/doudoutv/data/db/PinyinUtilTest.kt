package com.chen.doudoutv.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 拼音首字母：搜索结果能不能被「正确的拼音」命中，全靠这里。
 *
 * 历史 bug：用 Unicode 区间估算会把握「兰」算成 b、把「重」算成 z，
 * 用户按正确拼音搜反而搜不到。所以这里锁定几条容易错的读音。
 */
class PinyinUtilTest {

    @Test
    fun `common titles produce expected initials`() {
        assertEquals("qyn", PinyinUtil.computeInitials("庆余年"))
        assertEquals("djdh", PinyinUtil.computeInitials("大江大河"))
    }

    @Test
    fun `polyphonic word uses the dictionary reading`() {
        // 「重」在「重庆」里读 chong，字典读音必须是 cq 而不是 zq
        assertEquals("cq", PinyinUtil.computeInitials("重庆"))
        assertEquals("zz", PinyinUtil.computeInitials("株洲"))
    }

    @Test
    fun `ascii and digits survive`() {
        assertEquals("spider2", PinyinUtil.computeInitials("Spider 2"))
    }

    @Test
    fun `blank input yields empty string`() {
        assertEquals("", PinyinUtil.computeInitials(""))
        assertEquals("", PinyinUtil.computeInitials("   "))
    }

    @Test
    fun `result only contains lowercase letters and digits`() {
        val out = PinyinUtil.computeInitials("流浪地球 2：上海堡垒")
        assertTrue("非法字符: $out", out.all { it in 'a'..'z' || it in '0'..'9' })
        assertTrue(out.isNotBlank())
    }
}