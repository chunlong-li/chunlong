package com.chunlong.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.chunlong.app.databinding.ActivityMainBinding
import org.json.JSONObject

/**
 * 壳的主界面：
 *   空白首页  →  左侧悬浮箭头  →  切换面板（应用列表 / 添加 / 切换）
 * 每个应用是一个独立 WebView，切换只切显示，状态保留。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val ui = Handler(Looper.getMainLooper())

    private val apps = mutableListOf<AppEntry>()
    private val pages = HashMap<String, WebView>()
    private val injected = HashSet<String>()
    private val useOrder = ArrayList<String>()   // 最近使用顺序（末尾最新）
    private val reloginBusy = HashSet<String>()
    private val sslWarned = HashSet<String>()

    private var currentId: String? = null
    private var panelOpen = false
    private var exitArmed = false

    private val addLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode == Activity.RESULT_OK && data != null) {
            val raw = data.getStringExtra(AddAppActivity.EXTRA_ENTRY).orEmpty()
            val entry = runCatching { AppEntry.fromJson(JSONObject(raw)) }.getOrNull()
            if (entry != null) {
                val existed = AppStore.find(this, entry.id) != null
                AppStore.upsert(this, entry)
                reloadApps()
                // 编辑（重新登录）后：把该应用现有的 WebView 刷成已登录状态
                val wv = pages[entry.id]
                if (wv != null) {
                    injected.remove(entry.id)
                    if (entry.type == AppType.ZUPU1) injectZupuToken(wv, entry) else wv.reload()
                }
                showApp(entry)
                toast(if (existed) "已重新登录：" + entry.name else "已添加：" + entry.name)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Net.allowSelfSigned = Prefs.allowSelfSigned(this)
        b.root.clipChildren = false
        b.root.clipToPadding = false

        reloadApps()

        // 面板宽度：小屏不至于占满，大屏不至于太窄
        val pw = minOf(dp(300), (resources.displayMetrics.widthPixels * 0.84f).toInt())
        b.panelWrap.layoutParams = b.panelWrap.layoutParams.apply { width = pw }

        b.tvHomeTitle.text = Prefs.appTitle(this)
        b.panel.tvPanelTitle.text = Prefs.appTitle(this)
        b.panel.tvVersion.text = "v" + versionName()

        // ── 悬浮箭头 ──
        b.handle.onClick = { if (panelOpen) closePanel() else openPanel() }
        b.handle.onDragEnd = { y ->
            val avail = (b.root.height - b.handle.height).coerceAtLeast(1)
            Prefs.setHandleY(this, y / avail)
        }
        b.handle.visibility = if (Prefs.handleOn(this)) View.VISIBLE else View.GONE

        // ── 面板 ──
        b.scrim.setOnClickListener { closePanel() }
        b.panel.btnPanelClose.setOnClickListener { closePanel() }
        b.panel.rowAdd.setOnClickListener { addApp() }
        b.panel.rowSettings.setOnClickListener {
            startActivity(Intent(this, AppSettingsActivity::class.java))
        }
        b.btnHomeAdd.setOnClickListener { addApp() }
        b.tvHomeMenu.setOnClickListener { openPanel() }

        // 有上次用的应用就直接进它；第一次装/没有应用才是空白页 + 菜单
        val lastApp = AppStore.find(this, AppStore.currentId(this))
        if (lastApp != null) showApp(lastApp)

        b.root.post {
            val avail = (b.root.height - b.handle.height).coerceAtLeast(1)
            b.handle.translationY = avail * Prefs.handleY(this)
            if (lastApp == null) openPanel()
        }

        onBackPressedDispatcher.addCallback(this) { onShellBack() }
    }

    override fun onResume() {
        super.onResume()
        Net.allowSelfSigned = Prefs.allowSelfSigned(this)
        // 设置里可能改了名字 / 箭头开关
        b.tvHomeTitle.text = Prefs.appTitle(this)
        b.panel.tvPanelTitle.text = Prefs.appTitle(this)
        b.handle.visibility = if (Prefs.handleOn(this)) View.VISIBLE else View.GONE
        if (!panelOpen) b.handle.alpha = if (Prefs.handleOn(this)) 0.92f else 0f
        reloadApps()
    }

    // ───────────── 应用列表 / 面板 ─────────────

    private fun reloadApps() {
        apps.clear()
        apps.addAll(AppStore.apps(this))
        b.tvHomeHint.text = getString(if (apps.isEmpty()) R.string.home_hint else R.string.home_hint_multi)
        buildRows()
    }

    private fun buildRows() {
        b.panel.appsBox.removeAllViews()
        if (apps.isEmpty()) {
            val tv = TextView(this).apply {
                text = getString(R.string.panel_empty)
                setTextColor(0xFF7A6A56.toInt())
                textSize = 13f
                setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(dp(6), dp(16), dp(6), dp(16))
            }
            b.panel.appsBox.addView(tv)
            return
        }
        for (e in apps) b.panel.appsBox.addView(rowFor(e))
    }

    private fun rowFor(e: AppEntry): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(
                this@MainActivity,
                if (e.id == currentId) R.drawable.bg_app_row_current else R.drawable.bg_app_row
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            isFocusable = true
        }

        val icon = TextView(this).apply {
            text = e.type.letter
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_icon)
            backgroundTintList = ColorStateList.valueOf(e.type.color)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        }
        row.addView(icon)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(12) }
        }
        col.addView(TextView(this).apply {
            text = e.name
            setTextColor(0xFFF2E9DB.toInt())
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val sub = if (e.user.isNotBlank()) {
            e.type.label + " · " + e.user
        } else {
            e.base.removePrefix("http://").removePrefix("https://").trimEnd('/')
        }
        col.addView(TextView(this).apply {
            text = sub
            setTextColor(0xFFA69885.toInt())
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(col)

        row.addView(TextView(this).apply {
            text = if (e.id == currentId) "✓" else "›"
            setTextColor(if (e.id == currentId) 0xFF10B981.toInt() else 0xFF7A6A56.toInt())
            textSize = 16f
        })

        row.setOnClickListener { showApp(e) }
        row.setOnLongClickListener { appActions(e); true }
        return row
    }

    private fun addApp() {
        launchAdd(null)
    }

    private fun appActions(e: AppEntry) {
        val items = arrayOf(
            getString(R.string.action_rename),
            getString(R.string.action_edit),      // 改地址 / 重新登录（同一个页面）
            getString(R.string.action_reload),    // 刷新当前页面
            getString(R.string.action_delete)
        )
        AlertDialog.Builder(this)
            .setTitle(e.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> renameApp(e)
                    1 -> launchAdd(e)
                    2 -> reloadPage(e)
                    3 -> confirmDelete(e)
                }
            }
            .show()
    }

    /** 刷新某个应用的页面（页面还没建就先打开） */
    private fun reloadPage(e: AppEntry) {
        val wv = pages[e.id]
        if (wv == null) {
            showApp(e)
        } else {
            closePanel()
            wv.reload()
        }
    }

    /**
     * 打开「添加应用」页（同一套界面），编辑模式：地址/账号/密码已填好，
     * 提交成功后替换原来那条应用，而不是新增。
     */
    private fun launchAdd(edit: AppEntry?) {
        closePanel()
        val i = Intent(this, AddAppActivity::class.java)
        if (edit != null) {
            i.putExtra(AddAppActivity.EXTRA_EDIT_ID, edit.id)
            i.putExtra(AddAppActivity.EXTRA_NAME, edit.name)
            i.putExtra(AddAppActivity.EXTRA_BASE, edit.base)
            i.putExtra(AddAppActivity.EXTRA_USER, edit.user)
            i.putExtra(AddAppActivity.EXTRA_PASS, edit.pass)
            i.putExtra(AddAppActivity.EXTRA_REMEMBER, edit.remember)
            i.putExtra(AddAppActivity.EXTRA_TYPE, edit.type.key)
        }
        addLauncher.launch(i)
    }

    private fun renameApp(e: AppEntry) {
        val input = EditText(this).apply {
            setText(e.name)
            setSelection(e.name.length)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_rename)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isNotEmpty()) {
                    AppStore.upsert(this, e.copy(name = newName.take(16)))
                    reloadApps()
                }
            }
            .show()
    }

    private fun confirmDelete(e: AppEntry) {
        AlertDialog.Builder(this)
            .setTitle(R.string.action_delete)
            .setMessage(getString(R.string.delete_confirm, e.name))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                pages.remove(e.id)?.let { wv ->
                    b.webHost.removeView(wv)
                    wv.destroy()
                }
                injected.remove(e.id)
                AppStore.remove(this, e.id)
                if (currentId == e.id) {
                    currentId = null
                    showHome()
                }
                reloadApps()
                toast("已删除：" + e.name)
            }
            .show()
    }

    // ───────────── 面板动画 ─────────────

    private fun openPanel() {
        if (panelOpen) return
        panelOpen = true
        b.panelWrap.visibility = View.VISIBLE
        b.panelWrap.translationX = -b.panelWrap.width.toFloat()
        b.panelWrap.animate().translationX(0f).setDuration(220).start()
        b.scrim.visibility = View.VISIBLE
        b.scrim.animate().alpha(0.45f).setDuration(200).start()
        b.handle.animate().alpha(0f).setDuration(150).start()
        b.panel.tvPanelTitle.text = Prefs.appTitle(this)
    }

    private fun closePanel() {
        if (!panelOpen) return
        panelOpen = false
        b.panelWrap.animate().translationX(-b.panelWrap.width.toFloat()).setDuration(200)
            .withEndAction { b.panelWrap.visibility = View.INVISIBLE }.start()
        b.scrim.animate().alpha(0f).setDuration(180)
            .withEndAction { b.scrim.visibility = View.GONE }.start()
        b.handle.animate().alpha(if (Prefs.handleOn(this)) 0.92f else 0f).setDuration(180).start()
    }

    // ───────────── 应用切换 ─────────────

    private fun showApp(e: AppEntry) {
        currentId = e.id
        AppStore.setCurrent(this, e.id)
        val wv = webViewFor(e)
        useOrder.remove(e.id)
        useOrder.add(e.id)
        trimPages(e.id)
        for ((id, v) in pages) v.visibility = if (id == e.id) View.VISIBLE else View.GONE
        b.webHost.visibility = View.VISIBLE
        b.home.visibility = View.GONE
        if (wv.url == null) wv.loadUrl(e.base)
        buildRows()
        closePanel()
    }

    /** 同时活着的 WebView 最多 [MAX_PAGES] 个，超出就销毁最久没用的那个，别把内存吃光 */
    private fun trimPages(keepId: String) {
        if (pages.size <= MAX_PAGES) return
        val victim = useOrder.firstOrNull { it != keepId && pages.containsKey(it) } ?: return
        pages.remove(victim)?.let { wv ->
            b.webHost.removeView(wv)
            wv.destroy()
        }
        injected.remove(victim)
        useOrder.remove(victim)
    }

    /** 回调里拿最新的 entry（重新登录后 token 会变，别用旧的闭包变量） */
    private fun fresh(id: String): AppEntry? = apps.firstOrNull { it.id == id }

    private fun showHome() {
        currentId = null
        for (v in pages.values) v.visibility = View.GONE
        b.webHost.visibility = View.GONE
        b.home.visibility = View.VISIBLE
        buildRows()
    }

    /**
     * 返回键：
     *   菜单开着 → 先收菜单；
     *   网页里能后退（且偏好「后退优先」）→ 后退；
     *   其余情况（包括已经在应用里退到底）→ 「再按一次退出」，**不再退回空白首页**，
     *   因为已经装过应用的话，空白页只会让人觉得"应用被关掉了"。
     */
    private fun onShellBack() {
        if (panelOpen) { closePanel(); return }
        val id = currentId
        if (id != null) {
            val wv = pages[id]
            if (Prefs.backMode(this) == "web" && wv != null && wv.canGoBack()) {
                wv.goBack()
                return
            }
        }
        if (!exitArmed) {
            exitArmed = true
            toast(getString(R.string.exit_hint))
            ui.postDelayed({ exitArmed = false }, 2000)
        } else {
            finish()
        }
    }

    // ───────────── WebView ─────────────

    @SuppressLint("SetJavaScriptEnabled")
    private fun webViewFor(e: AppEntry): WebView {
        pages[e.id]?.let { return it }

        val wv = WebView(this)
        wv.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
        }
        wv.webChromeClient = object : WebChromeClient() {}
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (view == null || url == null) return
                val cur = fresh(e.id) ?: e
                if (cur.type == AppType.ZUPU1) {
                    if (url.contains("/login")) {
                        // 被顶号 / token 过期：有保存密码就静默重登一次
                        relogin(cur)
                        return
                    }
                    if (!injected.contains(cur.id) && cur.token.isNotBlank()) {
                        injectZupuToken(view, cur)
                    }
                } else if (url.contains("/login") || url.contains("#/login")) {
                    relogin(cur)
                }
            }

            /**
             * 自签名证书：自建服务（族谱网关 :4440、游戏厅 :7777 …）基本都是自签的，
             * WebView 默认「取消加载」→ 白屏什么都没。默认放行，可在设置里关掉。
             */
            override fun onReceivedSslError(
                view: WebView?,
                handler: android.webkit.SslErrorHandler?,
                error: android.net.http.SslError?
            ) {
                if (Prefs.allowSelfSigned(this@MainActivity)) {
                    handler?.proceed()
                    if (sslWarned.add(e.id)) {
                        toast("已放行自签名证书（自建服务器常见）")
                    }
                } else {
                    handler?.cancel()
                    toast("证书不受信任，已在设置里关闭「允许自签名证书」")
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                val u = request?.url?.toString() ?: return false
                val base = (fresh(e.id) ?: e).base
                if (u.startsWith(base) || u.startsWith("about:") || u.startsWith("javascript:")) return false
                // 站外链接交给系统浏览器
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
                return true
            }
        }
        b.webHost.addView(wv)
        pages[e.id] = wv
        return wv
    }

    /** 把 token / user 写进网页的 localStorage，再刷一次；只做一次 */
    private fun injectZupuToken(wv: WebView, e: AppEntry) {
        if (e.token.isBlank()) return
        injected.add(e.id)
        val js = """
            (function(){try{
              localStorage.setItem('token', ${jsStr(e.token)});
              localStorage.setItem('user', ${jsStr(e.userJson.ifBlank { "{}" })});
              localStorage.setItem('username', ${jsStr(e.user.ifBlank { "用户" })});
            }catch(e){}})();
        """.trimIndent()
        wv.evaluateJavascript(js) { wv.postDelayed({ wv.reload() }, 150) }
    }

    /** 登录失效后自动重登：用保存的密码；没存就让用户长按手动登 */
    private fun relogin(e: AppEntry) {
        if (!reloginBusy.add(e.id)) return
        if (e.pass.isBlank()) {
            reloginBusy.remove(e.id)
            toast("登录已失效，长按应用点「重新登录」")
            return
        }
        Thread {
            try {
                val updated = when (e.type.login) {
                    LoginKind.TOKEN -> {
                        val r = Net.loginZupu(e.base, e.user, e.pass)
                        val role = runCatching {
                            JSONObject(r.userJson).optString("role")
                        }.getOrDefault("")
                        e.copy(token = r.token, userJson = r.userJson, uid = r.uid, roleName = role)
                    }
                    LoginKind.COOKIE -> {
                        val cookies = Net.webLogin(e.base, AppProbe.loginPath(e.type), e.user, e.pass)
                        ui.post { Net.applyCookies(e.base + "/", cookies) }
                        e
                    }
                    LoginKind.NONE -> e
                }
                AppStore.upsert(this, updated)
                ui.post {
                    reloginBusy.remove(e.id)
                    reloadApps()
                    val wv = pages[e.id] ?: return@post
                    injected.remove(e.id)
                    if (updated.type == AppType.ZUPU1) {
                        injectZupuToken(wv, updated)
                    } else {
                        wv.reload()
                    }
                }
            } catch (ex: Exception) {
                ui.post {
                    reloginBusy.remove(e.id)
                    toast("重新登录失败：" + (ex.message ?: "未知错误"))
                }
            }
        }.start()
    }

    override fun onDestroy() {
        for (wv in pages.values) {
            runCatching {
                b.webHost.removeView(wv)
                wv.destroy()
            }
        }
        pages.clear()
        super.onDestroy()
    }

    // ───────────── 小工具 ─────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrDefault("")

    private companion object {
        const val MAX_PAGES = 4
    }

    private fun jsStr(s: String): String =
        "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ") + "'"
}
