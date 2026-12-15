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
    private lateinit var listAdapter: AppListAdapter
    private lateinit var touchHelper: androidx.recyclerview.widget.ItemTouchHelper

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

        setupAppList()      // 必须在第一次 reloadApps 之前（它会刷列表）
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
        b.panel.rowDownloads.setOnClickListener {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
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

    /**
     * 登录态巡检脚本：页面上出现了**可见的密码框** = 在要登录了。
     * 有些站的登录页不一定改 URL（SPA 用 hash 路由），只看 URL 会漏；
     * 只看 DOM 又容易被隐藏的登录表单误判，所以判断「可见」。
     */
    private val loginProbeJs = """(function(){try{
      var ps=document.querySelectorAll('input[type=password]');
      for(var i=0;i<ps.length;i++){
        var p=ps[i], r=p.getBoundingClientRect(), s=getComputedStyle(p);
        if(r.width>0&&r.height>0&&s.display!=='none'&&s.visibility!=='hidden'&&Number(s.opacity||1)>0) return 'login';
      }
      return 'ok';
    }catch(e){return 'ok'}})()"""

    private var loginSeenCount = 0
    private val reloginNotified = HashSet<String>()

    private val loginWatch = object : Runnable {
        override fun run() {
            if (!isFinishing && this@MainActivity::b.isInitialized) {
                val id = currentId
                val e = id?.let { fresh(it) }
                val wv = id?.let { pages[it] }
                if (e != null && wv != null && e.type.login != LoginKind.NONE && wv.visibility == View.VISIBLE) {
                    wv.evaluateJavascript(loginProbeJs) { raw ->
                        val r = (raw ?: "").trim('"').trim()
                        if (r == "login") {
                            // 连续两次看到登录框才动手，免得页面加载中途误判
                            loginSeenCount++
                            if (loginSeenCount >= 2) {
                                loginSeenCount = 0
                                relogin(e, silent = true)
                            }
                        } else {
                            loginSeenCount = 0
                            reloginNotified.remove(e.id)
                        }
                    }
                }
            }
            ui.postDelayed(this, 3000)
        }
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(loginWatch)
        ui.postDelayed(loginWatch, 2000)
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
        val n = DownloadStore.records(this).size
        b.panel.tvDownloadCount.text = if (n > 0) n.toString() else ""
        buildRows()
    }

    /** 列表 + 拖拽排序：只有按住「≡」才起拖，其它位置长按仍是操作菜单 */
    private fun setupAppList() {
        listAdapter = AppListAdapter(
            ctx = this,
            onOpen = { showApp(it) },
            onActions = { appActions(it) },
            onStartDrag = { vh ->
                b.panel.rvApps.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                touchHelper.startDrag(vh)
            }
        )
        b.panel.rvApps.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
        b.panel.rvApps.adapter = listAdapter
        b.panel.rvApps.itemAnimator?.changeDuration = 120

        touchHelper = androidx.recyclerview.widget.ItemTouchHelper(object :
            androidx.recyclerview.widget.ItemTouchHelper.Callback() {
            override fun getMovementFlags(
                rv: androidx.recyclerview.widget.RecyclerView,
                vh: androidx.recyclerview.widget.RecyclerView.ViewHolder
            ) = makeMovementFlags(
                androidx.recyclerview.widget.ItemTouchHelper.UP or
                    androidx.recyclerview.widget.ItemTouchHelper.DOWN,
                0
            )

            // 长按不进入拖拽：长按留给「改名/改地址/删除」菜单
            override fun isLongPressDragEnabled() = false

            override fun onMove(
                rv: androidx.recyclerview.widget.RecyclerView,
                vh: androidx.recyclerview.widget.RecyclerView.ViewHolder,
                target: androidx.recyclerview.widget.RecyclerView.ViewHolder
            ): Boolean = listAdapter.move(vh.bindingAdapterPosition, target.bindingAdapterPosition)

            override fun onSwiped(
                vh: androidx.recyclerview.widget.RecyclerView.ViewHolder,
                direction: Int
            ) {}

            override fun clearView(
                rv: androidx.recyclerview.widget.RecyclerView,
                vh: androidx.recyclerview.widget.RecyclerView.ViewHolder
            ) {
                super.clearView(rv, vh)
                persistOrder()
            }
        })
        touchHelper.attachToRecyclerView(b.panel.rvApps)
    }

    /** 拖完落盘：数组顺序就是显示顺序 */
    private fun persistOrder() {
        val ordered = listAdapter.ordered()
        if (ordered.isEmpty()) return
        apps.clear()
        apps.addAll(ordered)
        AppStore.save(this, ordered)
    }

    private fun buildRows() {
        b.panel.tvEmpty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
        b.panel.rvApps.visibility = if (apps.isEmpty()) View.GONE else View.VISIBLE
        listAdapter.submit(apps, currentId)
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
        listAdapter.setCurrent(e.id)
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
        listAdapter.setCurrent(null)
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
        wv.webChromeClient = object : WebChromeClient() {
            // <input type="file"> 上传：打开系统文件选择器
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return openFileChooser(fileChooserParams)
            }
        }
        // 下载链接：交给内置下载器（记录进「下载管理」）
        wv.setDownloadListener { url, _ua, disposition, mime, length ->
            if (url.isNullOrBlank()) return@setDownloadListener
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                toast(getString(R.string.downloads_unsupported))
                return@setDownloadListener
            }
            val rec = Downloader.enqueue(this, e.id, e.name, url, disposition, mime, length)
            toast(getString(R.string.downloads_started, rec.fileName))
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (view == null || url == null) return
                val cur = fresh(e.id) ?: e
                if (cur.type == AppType.ZUPU1) {
                    if (url.contains("/login")) {
                        // 被顶号 / token 过期：有保存密码就静默重登一次
                        relogin(cur, silent = true)
                        return
                    }
                    if (!injected.contains(cur.id) && cur.token.isNotBlank()) {
                        injectZupuToken(view, cur)
                    }
                } else if (url.contains("/login") || url.contains("#/login")) {
                    relogin(cur, silent = true)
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
    private fun relogin(e: AppEntry, silent: Boolean = false) {
        if (!reloginBusy.add(e.id)) return
        if (e.pass.isBlank()) {
            reloginBusy.remove(e.id)
            if (!silent || reloginNotified.add(e.id)) {
                toast("登录已失效，长按应用点「重新登录」")
            }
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

    // ───────────── 上传：<input type=file> ─────────────

    private var fileChooserCallback: android.webkit.ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val cb = fileChooserCallback
        fileChooserCallback = null
        if (cb == null) return@registerForActivityResult
        if (res.resultCode != Activity.RESULT_OK) {
            cb.onReceiveValue(null)
            return@registerForActivityResult
        }
        val data = res.data
        val uris: Array<Uri>? = when {
            data?.clipData != null && data.clipData!!.itemCount > 0 ->
                Array(data.clipData!!.itemCount) { i -> data.clipData!!.getItemAt(i).uri }
            data?.data != null -> arrayOf(data.data!!)
            else -> null
        }
        cb.onReceiveValue(uris)
    }

    private fun openFileChooser(params: WebChromeClient.FileChooserParams?): Boolean {
        val mimes = params?.acceptTypes.orEmpty()
            .map { it.trim() }
            .filter { it.contains("/") }        // "image/*" 这种；".pdf" 之类的扩展名忽略
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            when {
                mimes.size == 1 -> type = mimes[0]
                mimes.isNotEmpty() -> {
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
                }
                else -> type = "*/*"
            }
            putExtra(
                Intent.EXTRA_ALLOW_MULTIPLE,
                params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
            )
        }
        return try {
            fileChooserLauncher.launch(Intent.createChooser(intent, "选择文件"))
            true
        } catch (e: Exception) {
            false
        }
    }

    // ───────────── 小工具 ─────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onPause() {
        ui.removeCallbacks(loginWatch)
        super.onPause()
    }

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
