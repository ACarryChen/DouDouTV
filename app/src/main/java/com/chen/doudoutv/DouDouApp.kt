package com.chen.doudoutv

import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import okhttp3.Dns
import okhttp3.OkHttpClient
import com.chen.doudoutv.core.AppIcon
import com.chen.doudoutv.core.AppIconSwitcher
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.core.VideoCache
import com.chen.doudoutv.data.db.AppDatabase
import com.chen.doudoutv.data.image.PicHeaderInterceptor
import com.chen.doudoutv.data.scrape.ScrapeStrategy
import com.chen.doudoutv.data.tmdb.TmdbIpStore
import com.chen.doudoutv.ui.theme.isTelevision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DouDouTvApp : com.fongmi.android.tv.App(), ImageLoaderFactory {

    val db: AppDatabase by lazy { AppDatabase.get(this) }

    /** 应用级依赖图：仓储等单例都从这里取，不再经 `DouDouTvApp.instance` */
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // super.onCreate：Notify 建通知渠道 + 注册 Activity 生命周期回调（App.activity() 追踪）。
        // 继承 FongMi App 是初始化其运行时的最短路径：instance / 主线程 Handler / catvod Init
        // 都在它的构造与 attachBaseContext 里就位，PlayerManager 全家桶直接可用。
        instance = this
        Prefs.init(this)
        // 桌面图标：启动时按 Prefs 对齐一次系统里的入口启停状态
        //（清数据、装新包后系统会回落到清单默认值，跟用户选的那套对不上）
        AppIconSwitcher.sync(this, AppIcon.from(Prefs.appIcon))
        // 端口顺序是承重链（顺序反了 Nano 抢走 9978，壳代理请求全打到它拿 500）：
        // ① 先占 8964+9978（壳探测起点+兜底端口）；
        // ② 再启动 FongMi Nano（9978 被占自动退 9979），plain jar 爬虫地址由它处理；
        // ③ 通告 catvod 静态端口：Proxy.port 进程级共享（壳 dex 经 parent-first 解析到同一个类），
        //    爬虫拼 http://127.0.0.1:<port>/proxy?do=xx 时端口必须已就位，否则恒 -1 → Malformed URL。
        com.chen.doudoutv.data.tvbox.LocalProxyServer.start()
        com.fongmi.android.tv.server.Server.get().start()
        com.github.catvod.Proxy.set(com.chen.doudoutv.data.tvbox.LocalProxyServer.proxyPort)
        // 网盘直链的磁盘缓存只记一个 applicationContext，真正的 SimpleCache 到首次取数才建
        VideoCache.init(this)
        // fongmi 档的网速计量：舱内数据源把真实网络字节回调到全局 DownloadMeter（classic 走自己的拦截器，两档同口径）
        com.fongmi.android.tv.player.exo.ExoMediaSourceFactory.networkTransferListener =
            com.chen.doudoutv.player.FongMiNetworkMeter

        // 记录未捕获异常：MIUI 有时会吞掉 crash 缓冲区日志，
        // 这里额外写一份到应用私有目录，方便排查"闪退但没有崩溃日志"的问题。
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val file = java.io.File(filesDir, "crash_last.txt")
                file.writeText(
                    "time=${System.currentTimeMillis()}\nthread=${thread.name}\n" +
                        Log.getStackTraceString(error)
                )
            }
            previous?.uncaughtException(thread, error)
        }

        // 启动时判定刮削方案：总开关开启且令牌非空才走 TMDB，否则沿用原有方案。
        // 这里只做本地判断，不发网络请求，所以不会拖慢冷启动。
        val engine = ScrapeStrategy.refresh()

        // TMDB 海外 IP 池：GFW 污染了 DNS，只能直连 AWS Cloudfront 真实 IP，
        // 而 IP 池每周滚动。后台从 CheckTMDB 仓库拉最新 IP 覆盖旧值，
        // 连不通的 IP 由 TmdbClient 的 EventListener 自动冷却剔除。
        // 后台线程执行，不阻塞冷启动；拉取失败也不影响任何功能。
        TmdbIpStore.init(this)
        appScope.launch { TmdbIpStore.refresh() }
    }

    /**
     * Coil 全局 ImageLoader：开启淡入，
     * 让「先出占位、再到清晰图」的切换更平滑，不闪白也不闪黑。
     *
     * [PicHeaderInterceptor] 负责拆 TVBox 海报直链末尾的 @Referer= / @User-Agent= 后缀，
     * 否则豆瓣图床会把整串当路径并返回 418（表现为大量卡片没有封面）。
     *
     * TmdbIpStore.tmdbDns（精细路由）让 image.tmdb.org 走每日刷新的 IP 池：
     * 国内 DNS 污染下直连 TMDB 域名经常失败，刮削图（分类页、继续观看卡）会先请求
     * image.tmdb.org → 被墙 → 回落到源站直链，多等几百毫秒。
     * 注入精细路由 Dns 后，Coil 只有 TMDB 域名走 IP 池，非 TMDB（豆瓣图床等）
     * 透传系统 DNS，不会误伤源站缩略图。
     */
    override fun newImageLoader(): ImageLoader {
        // TV 端低端 GPU 大面积 alpha 混合吃不消：一屏海报同时做 220ms 淡入，
        // 每帧都要重画整屏卡片，实测掉帧里「Slow issue draw commands」占一半。
        // TV 直接出图，手机端保留淡入过渡。
        val client = OkHttpClient.Builder()
            .dns(TmdbIpStore.tmdbDns)
            .build()
        return ImageLoader.Builder(this)
            .crossfade(!isTelevision())
            .components { add(PicHeaderInterceptor()) }
            .okHttpClient(client)
            // 内存缓存默认占可用内存 25%，TV 低内存设备（1~2GB、系统占大半）下会挤压
            // 播放器缓冲和 Compose 位图；海报流以小图为主，下调到 15% 依然够用
            .memoryCache(
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            )
            // 不透明位图用 RGB_565 省一半内存；带透明通道的海报/角标自动回退 ARGB_8888，视觉无损
            .allowRgb565(true)
            // 豆瓣/网盘图床的缓存头普遍不规范（no-cache / max-age=0），忽略之避免海报频繁回源
            .respectCacheHeaders(false)
            .build()
    }

    companion object {
        lateinit var instance: DouDouTvApp
            private set

        /** 应用级后台任务作用域：IP 池刷新这类不阻塞 UI 的活儿都挂这里。 */
        private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
