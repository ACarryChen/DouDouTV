package com.chen.doudoutv.core

import android.content.Context
import android.content.SharedPreferences

/**
 * 直播源持久化：当前选中的直播源 + 用户自定义直播源列表。
 *
 * 只认 TVBox spider live（有 API + jar）和普通 URL（m3u8 / txt / json）。
 * 电视端顶栏管理弹窗里用户可以添加 / 切换 / 删除自定义源。
 */
object LiveSourcePrefs {

    private const val KEY_CURRENT = "live.current"
    private const val KEY_CURRENT_NAME = "live.current_name"
    private const val KEY_SOURCES = "live.sources" // JSON 字符串，每项 {"name":"xx","url":"xx"}
    private const val KEY_TVBOX_LIVE_URL = "live.tvbox_live_url" // TVBox 配置里的 live 字段

    data class LiveSource(
        val name: String,
        val url: String,
        val fromTvBox: Boolean = false
    ) {
        val isCustom: Boolean get() = !fromTvBox && url.isNotBlank()
    }

    /** 内置公共直播源（验证代码链路用） */
    val BUILTIN_SOURCES = listOf(
        LiveSource("Apple HLS 测试源", "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8"),
        LiveSource("PBS 测试直播", "https://www.pbs.org/thirteen/live-stream/playlist.m3u8")
    )

    private fun sp(ctx: Context): SharedPreferences {
        val app = ctx.applicationContext
        // 与 PreferenceManager 默认文件名保持一致（<包名>_preferences），历史设置不能丢
        return app.getSharedPreferences("${app.packageName}_preferences", Context.MODE_PRIVATE)
    }

    /** 当前生效的直播源（名称 + url）。url 为空时表示「还没配过」 */
    fun current(ctx: Context): LiveSource {
        val name = sp(ctx).getString(KEY_CURRENT_NAME, "") ?: ""
        val url = sp(ctx).getString(KEY_CURRENT, "") ?: ""
        return LiveSource(name.ifBlank { "默认源" }, url)
    }

    fun saveCurrent(ctx: Context, name: String, url: String) {
        val prefs = sp(ctx)
        val old = prefs.getString(KEY_CURRENT, "") ?: ""
        prefs.edit()
            .putString(KEY_CURRENT_NAME, name)
            .putString(KEY_CURRENT, url)
            .commit() // commit() 同步写盘：apply() 异步刷盘虽然内存可见，但某些厂商定制 SP 实现里
                      // apply 的内存写也可能被延后——commit 彻底消除这个竞态，TV/手机都用同一份
    }

    fun currentNow(ctx: Context): LiveSource {
        return current(ctx)
    }

    fun saveTvBoxLiveUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString(KEY_TVBOX_LIVE_URL, url).apply()
        // 如果用户还没手动选过源，自动切到 TVBox 提供的 live
        if (current(ctx).url.isBlank()) {
            saveCurrent(ctx, "TVBox 直播", url)
        }
    }

    fun tvBoxLiveUrl(ctx: Context): String = sp(ctx).getString(KEY_TVBOX_LIVE_URL, "") ?: ""

    /** 用户手动添加/管理的自定义直播源列表 */
    fun customSources(ctx: Context): List<LiveSource> {
        val raw = sp(ctx).getString(KEY_SOURCES, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return runCatching {
            com.google.gson.Gson().fromJson(raw, List::class.java)
                .map { (it as Map<*, *>).let { m -> LiveSource(m["name"].toString(), m["url"].toString()) } }
        }.getOrDefault(emptyList())
    }

    fun saveCustomSources(ctx: Context, sources: List<LiveSource>) {
        val json = sources.map { mapOf("name" to it.name, "url" to it.url) }
        sp(ctx).edit().putString(KEY_SOURCES, com.google.gson.Gson().toJson(json)).apply()
    }
}
