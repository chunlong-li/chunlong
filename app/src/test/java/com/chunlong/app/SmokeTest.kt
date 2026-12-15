package com.chunlong.app

import android.content.Intent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * 启动级冒烟测试：这个项目没有真机可跑，用 Robolectric 在 JVM 里把每个 Activity 真inflate 一遍、
 * 走一遍 onCreate，能拦住「一装上去就崩」这类问题（布局 id 写错、binding 为空、空指针）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmokeTest {

    /** 让 RecyclerView 真的量一遍、布局一遍，然后取第一行（Robolectric 里不会自动布局） */
    private fun firstRow(a: MainActivity): View {
        val rv = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvApps)
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
        )
        rv.layout(0, 0, 1080, 2000)
        ShadowLooper.idleMainLooper()
        return rv.getChildAt(0)
    }

    /** 在对话框里找第一个 ListView（setItems 的菜单） */
    private fun firstListView(v: View): android.widget.ListView? {
        if (v is android.widget.ListView) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) firstListView(v.getChildAt(i))?.let { return it }
        }
        return null
    }

    @Test
    fun 主界面能起来_首帧后菜单自动弹出() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()

        val root = a.findViewById<View>(R.id.root)
        val panel = a.findViewById<View>(R.id.panelWrap)
        val handle = a.findViewById<View>(R.id.handle)
        assertNotNull(root)
        assertNotNull(panel)
        assertNotNull(handle)

        // 首帧后自动弹出菜单（空白页 + 菜单）
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, panel.visibility)

        // 空白页在，WebView 容器藏着
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.home).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.webHost).visibility)
    }

    @Test
    fun 启动直接进上次用的应用() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppStore.save(
            ctx,
            mutableListOf(AppEntry(typeKey = AppType.JIGONG.key, name = "记工", base = "http://127.0.0.1:8910"))
        )
        AppStore.setCurrent(ctx, AppStore.apps(ctx)[0].id)

        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()

        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.webHost).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.home).visibility)
        // 不自动弹菜单
        assertEquals(View.INVISIBLE, a.findViewById<View>(R.id.panelWrap).visibility)
    }

    @Test
    fun 重新登录_打开添加应用页并带上地址账号() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppStore.save(
            ctx,
            mutableListOf(
                AppEntry(
                    typeKey = AppType.ZUPU1.key, name = "族谱系统",
                    base = "http://192.168.1.100:8080", user = "demo"
                )
            )
        )
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()

        val row = firstRow(a)
        assertNotNull("列表里应有应用行", row)
        row.performLongClick()
        ShadowLooper.idleMainLooper()

        val menu = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertNotNull("长按应弹出操作菜单", menu)
        firstListView(menu!!.window!!.decorView)!!.performItemClick(null, 1, 1L)  // 第二项：重新登录 / 换账号
        ShadowLooper.idleMainLooper()

        val intent = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertNotNull("应该打开添加应用页", intent)
        assertEquals(AddAppActivity::class.java.name, intent.component?.className)
        assertEquals("http://192.168.1.100:8080", intent.getStringExtra(AddAppActivity.EXTRA_BASE))
        assertEquals("demo", intent.getStringExtra(AddAppActivity.EXTRA_USER))
    }

    @Test
    fun 编辑模式自动填好地址账号密码() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val i = Intent(ctx, AddAppActivity::class.java).apply {
            putExtra(AddAppActivity.EXTRA_EDIT_ID, "app-1")
            putExtra(AddAppActivity.EXTRA_TYPE, AppType.ZUPU1.key)
            putExtra(AddAppActivity.EXTRA_BASE, "http://192.168.1.100:8910")
            putExtra(AddAppActivity.EXTRA_USER, "demo")
            putExtra(AddAppActivity.EXTRA_PASS, "123456")
        }
        val a = Robolectric.buildActivity(AddAppActivity::class.java, i).setup().get()

        assertEquals(
            "http://192.168.1.100:8910",
            a.findViewById<android.widget.EditText>(R.id.etAddress).text.toString()
        )
        assertEquals(
            "demo",
            a.findViewById<android.widget.EditText>(R.id.etUser).text.toString()
        )
        assertEquals(
            "123456",
            a.findViewById<android.widget.EditText>(R.id.etPass).text.toString()
        )
        // 编辑模式标题换成「重新登录」
        assertEquals(
            a.getString(R.string.relogin_title),
            a.findViewById<android.widget.TextView>(R.id.tvTitle).text.toString()
        )
    }

    @Test
    fun 在应用里按两次返回直接退出_不回空白页() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppStore.save(
            ctx,
            mutableListOf(
                AppEntry(typeKey = AppType.ZUPU1.key, name = "族谱系统", base = "http://127.0.0.1:8080")
            )
        )
        AppStore.setCurrent(ctx, AppStore.apps(ctx)[0].id)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()

        // 第一下：只提示，不退出、也不回到空白页
        a.onBackPressedDispatcher.onBackPressed()
        org.junit.Assert.assertFalse(a.isFinishing)
        assertEquals(View.GONE, a.findViewById<View>(R.id.home).visibility)

        // 第二下：直接退出
        a.onBackPressedDispatcher.onBackPressed()
        org.junit.Assert.assertTrue(a.isFinishing)
    }

    @Test
    fun 免登录应用也能改地址_第2项打开修改页() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppStore.save(
            ctx,
            mutableListOf(
                AppEntry(
                    typeKey = AppType.GAMEHUB.key, name = "游戏厅",
                    base = "https://game.lijiacore.com:7777"
                )
            )
        )
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()

        firstRow(a).performLongClick()
        ShadowLooper.idleMainLooper()
        val menu = org.robolectric.shadows.ShadowDialog.getLatestDialog()!!
        firstListView(menu.window!!.decorView)!!.performItemClick(null, 1, 1L)
        ShadowLooper.idleMainLooper()

        val intent = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertNotNull("免登录应用也应能打开修改页", intent)
        assertEquals(
            "https://game.lijiacore.com:7777",
            intent.getStringExtra(AddAppActivity.EXTRA_BASE)
        )
    }

    @Test
    fun 第3项是刷新页面_不跳转() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        AppStore.save(
            ctx,
            mutableListOf(
                AppEntry(
                    typeKey = AppType.GAMEHUB.key, name = "游戏厅",
                    base = "https://game.lijiacore.com:7777"
                )
            )
        )
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()

        firstRow(a).performLongClick()
        ShadowLooper.idleMainLooper()
        val menu = org.robolectric.shadows.ShadowDialog.getLatestDialog()!!
        firstListView(menu.window!!.decorView)!!.performItemClick(null, 2, 2L)
        ShadowLooper.idleMainLooper()

        assertEquals(null, org.robolectric.Shadows.shadowOf(a).nextStartedActivity)
    }

    @Test
    fun 空列表时面板显示引导文案() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.tvEmpty).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.rvApps).visibility)
    }

    @Test
    fun 添加应用页能起来() {
        val a = Robolectric.buildActivity(AddAppActivity::class.java).setup().get()
        assertNotNull(a.findViewById<View>(R.id.etAddress))
        assertNotNull(a.findViewById<View>(R.id.btnSave))
    }

    @Test
    fun 设置页能起来() {
        val a = Robolectric.buildActivity(AppSettingsActivity::class.java).setup().get()
        assertNotNull(a.findViewById<View>(R.id.rowName))
        assertNotNull(a.findViewById<View>(R.id.spBackMode))
    }

    @Test
    fun 发现页能起来() {
        val a = Robolectric.buildActivity(DiscoveryActivity::class.java).setup().get()
        assertNotNull(a.findViewById<View>(R.id.list))
    }

    @Test
    fun 应用名可以改_改完主界面读得到() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        ShadowLooper.idleMainLooper()
        Prefs.setAppTitle(a, "我家的门户")
        assertEquals("我家的门户", Prefs.appTitle(a))
        // 回到前台后标题跟着变
        controller.pause()
        controller.resume()
        val title = a.findViewById<android.widget.TextView>(R.id.tvHomeTitle)
        assertEquals("我家的门户", title.text.toString())
    }

    @Test
    fun 应用增删改查() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        AppStore.save(a, mutableListOf())
        val e = AppEntry(typeKey = AppType.JIGONG.key, name = "记工", base = "http://127.0.0.1:8910")
        AppStore.upsert(a, e)
        assertEquals(1, AppStore.apps(a).size)
        assertEquals("记工", AppStore.apps(a)[0].name)

        AppStore.upsert(a, e.copy(name = "工地记工"))
        assertEquals("工地记工", AppStore.apps(a)[0].name)

        AppStore.remove(a, e.id)
        assertEquals(0, AppStore.apps(a).size)
    }

    @Test
    fun 拖动排序_顺序会按拖的结果排列() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val a = AppEntry(typeKey = AppType.ZUPU1.key, name = "族谱", base = "http://127.0.0.1:8080")
        val b = AppEntry(typeKey = AppType.JIGONG.key, name = "记工", base = "http://127.0.0.1:8910")
        val c = AppEntry(typeKey = AppType.KB.key, name = "知识库", base = "http://127.0.0.1:8090")
        val adapter = AppListAdapter(ctx, {}, {}, {})
        adapter.submit(listOf(a, b, c), null)

        // 把第 1 个拖到最后
        adapter.move(0, 2)
        assertEquals(listOf("记工", "知识库", "族谱"), adapter.ordered().map { it.name })

        // 再拖回最前
        adapter.move(2, 0)
        assertEquals(listOf("族谱", "记工", "知识库"), adapter.ordered().map { it.name })

        // 顺序存下来后读出来还是这个顺序
        AppStore.save(ctx, adapter.ordered())
        assertEquals(listOf("族谱", "记工", "知识库"), AppStore.apps(ctx).map { it.name })
    }

    @Test
    fun 下载支持断点续传_从已有字节继续() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val payload = ByteArray(300 * 1024) { (it % 251).toByte() }

        // 极简 HTTP 服务器（支持 Range，回 206）：Android 测试类路径里没有 com.sun.net.httpserver
        val ss = java.net.ServerSocket(0)
        val port = ss.localPort
        val srv = Thread {
            try {
                while (true) {
                    val sock = ss.accept()
                    sock.use { sk ->
                        val rd = sk.getInputStream().bufferedReader()
                        rd.readLine() ?: return@use
                        var range: String? = null
                        while (true) {
                            val h = rd.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.lowercase().startsWith("range:")) range = h.substringAfter(':').trim()
                        }
                        val out = sk.getOutputStream()
                        if (range != null && range.startsWith("bytes=")) {
                            val start = range.removePrefix("bytes=").substringBefore('-').toInt()
                            val rest = payload.size - start
                            out.write(("HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Range: bytes $start-${payload.size - 1}/${payload.size}\r\n" +
                                "Content-Length: $rest\r\n" +
                                "Content-Type: application/octet-stream\r\n" +
                                "Connection: close\r\n\r\n").toByteArray())
                            out.write(payload, start, rest)
                        } else {
                            out.write(("HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${payload.size}\r\n" +
                                "Content-Type: application/octet-stream\r\n" +
                                "Connection: close\r\n\r\n").toByteArray())
                            out.write(payload)
                        }
                        out.flush()
                    }
                }
            } catch (e: Exception) {
                // 关服务器时 accept 抛异常，忽略
            }
        }.apply { isDaemon = true; start() }

        try {
            val rec = DownloadRecord(
                url = "http://127.0.0.1:$port/file.bin", fileName = "file.bin",
                status = DownloadRecord.STATUS_FAILED, done = 100_000L
            )
            // 先造一个「下了一半」的本地文件
            DownloadStore.fileFor(ctx, rec).apply {
                parentFile?.mkdirs()
                java.io.FileOutputStream(this).use { it.write(payload, 0, 100_000) }
            }
            DownloadStore.upsert(ctx, rec)

            Downloader.resume(ctx, rec)

            var status = ""
            val deadline = System.currentTimeMillis() + 10000
            while (System.currentTimeMillis() < deadline) {
                status = DownloadStore.records(ctx).firstOrNull { it.id == rec.id }?.status.orEmpty()
                if (status == DownloadRecord.STATUS_DONE) break
                Thread.sleep(50)
            }
            assertEquals(DownloadRecord.STATUS_DONE, status)
            val got = DownloadStore.fileFor(ctx, rec).readBytes()
            assertTrue("应该正好是原文件（没多没少）", got.contentEquals(payload))
        } finally {
            runCatching { ss.close() }
        }
    }

    @Test
    fun 地址识别规则() {
        // 纯离线规则：标题 → 类型（网络探测在真实环境里做，这里只测名字/后缀清理）
        assertEquals("族谱系统", AppProbe.Result(AppType.ZUPU1, "族谱系统", "").name)
        assertEquals("/api/login", AppProbe.loginPath(AppType.JIGONG))
        assertEquals("/api/kb/login", AppProbe.loginPath(AppType.KB))
        assertEquals("/api/auth/login", AppProbe.loginPath(AppType.ZUPU2))
        assertEquals("", AppProbe.loginPath(AppType.ZUPU1))
        assertEquals(AppType.GENERIC, AppType.of("不存在的类型"))
    }
}
