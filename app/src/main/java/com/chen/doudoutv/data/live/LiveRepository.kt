package com.chen.doudoutv.data.live

import com.fongmi.android.tv.api.LiveApi
import com.fongmi.android.tv.bean.Channel
import com.fongmi.android.tv.bean.Group
import com.fongmi.android.tv.bean.Live

/**
 * 直播数据仓库：底层完全复用 FongMi 的 LiveApi / LiveParser。
 *
 * FongMi 的 Live 对象结构正好就是我们要的：
 *   Live  → 一个直播源（凤凰直播 / 电视家 / IPTV 等）
 *     └─ groups: List<Group>
 *          └─ channel: List<Channel>
 *
 * LiveParser 自动识别并解析 m3u8 / txt / json 三种常见格式。
 */
object LiveRepository {

    /**
     * 从一个直播源 URL 解析出完整的 Live 对象（包含所有 Group + Channel）。
     *
     * 支持：
     *   · 远程 m3u8       — url 以 http(s) 开头，LiveApi.parse() 内部走 OkHttp 拉清单
     *   · 远程 txt         — 同上，#genre# 分组 / name,url 行
     *   · 远程 json        — url 结尾是 json 或以 [ 开头的文本
     *   · 本地 spider live — Live.api + Live.jar 配置好 spider，内部走 spider.liveContent()
     *
     * 空源 / 无法解析 → 返回空 Live
     */
    suspend fun parse(url: String, spider: String = ""): Live =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val live = if (spider.isNotBlank()) {
                // TVBox spider live：配置 api + jar 让 FongMi 内部走 spider.liveContent()
                Live().apply {
                    name = "TVBox"
                    api = spider
                    jar = spider
                    this.url = url
                }
            } else {
                Live("Custom", url)
            }
            LiveApi.parse(live)
            // 地址失效时 FongMi 常返回空分组而不抛异常 —— 空结果视为失败向上抛，
            // 调用方才能走「报错 + 弹源列表」降级，而不是拿到空 Live 装作成功一直转圈
            if (live.groups.isEmpty()) error("直播源不可用，没有解析到任何频道")
            live
        }

    /** 从一个 Live 对象里拿出所有分组 + 频道的平铺统计 */
    fun stats(live: Live): Pair<Int, Int> {
        val groups = live.groups
        val channels = groups.sumOf { it.channel.size }
        return groups.size to channels
    }

    /**
     * 合并多个直播源为一个 Live（来源页 LIVE 兜底链路用）。
     * 同名分组合并频道（复用 FongMi Group.add 的同名去重 + 多地址合并），其余分组追加；
     * 全部没有频道时返回 null，调用方走解析失败路径。
     */
    fun merge(lives: List<Live>): Live? {
        val merged = Live("Live", "")
        for (live in lives) {
            for (g in live.groups) {
                if (g.channel.isEmpty()) continue
                val target = merged.groups.find { it.name == g.name }
                    ?: Group(g.name).also { merged.groups.add(it) }
                for (ch in g.channel) target.add(ch)
            }
        }
        return merged.takeIf { merged.groups.any { it.channel.isNotEmpty() } }
    }
}

/** 从 FongMi Live 里拿出全部 Group 列表（给 LiveScreen 渲染分类用） */
fun Live.allGroups(): List<Group> = groups.filter { it.channel.isNotEmpty() }

/** Group 内全部频道 */
fun Group.allChannels(): List<Channel> = channel
