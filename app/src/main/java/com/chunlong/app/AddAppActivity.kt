package com.chunlong.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.chunlong.app.databinding.ActivityAddAppBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 添加应用：地址 / 账号 / 密码 / 记住密码。
 * 地址填完自动探测是什么系统（族谱 / 记工 / 知识库 / 游戏厅 / 通用网页），
 * 再按那个系统的接口登录；能免登录的就把登录态交给 WebView。
 */
class AddAppActivity : AppCompatActivity() {

    private lateinit var b: ActivityAddAppBinding
    private val ui = Handler(Looper.getMainLooper())
    private var editId: String? = null
    private var editName: String = ""
    private var lastProbe: AppProbe.Result? = null
    private var probedFor = ""
    private var busy = false

    private val probeTask = Runnable { startProbe() }

    private val discoverLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val addr = res.data?.getStringExtra("address").orEmpty()
        if (addr.isNotBlank()) {
            b.etAddress.setText(addr)
            b.etAddress.setSelection(addr.length)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAddAppBinding.inflate(layoutInflater)
        setContentView(b.root)
        Net.allowSelfSigned = Prefs.allowSelfSigned(this)

        b.btnBack.setOnClickListener { finish() }

        // 编辑模式（从「重新登录 / 换账号」进来）：地址、账号、密码都填好
        editId = intent.getStringExtra(EXTRA_EDIT_ID)
        editName = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val isEdit = !editId.isNullOrBlank()
        if (isEdit) applyEditChrome(AppType.of(intent.getStringExtra(EXTRA_TYPE)))

        // 地址历史下拉
        val hosts = Prefs.addresses(this).toMutableList()
        val editBase = intent.getStringExtra(EXTRA_BASE).orEmpty()
        if (isEdit && editBase.isNotBlank() && hosts.none { it == editBase }) hosts.add(0, editBase)
        if (hosts.isNotEmpty()) {
            b.etAddress.setAdapter(
                ArrayAdapter(this, android.R.layout.simple_list_item_1, hosts)
            )
            b.etAddress.setOnClickListener { b.etAddress.showDropDown() }
        }
        b.etAddress.setText(if (isEdit) editBase else hosts.firstOrNull().orEmpty())
        if (isEdit) {
            b.etUser.setText(intent.getStringExtra(EXTRA_USER).orEmpty())
            b.etPass.setText(intent.getStringExtra(EXTRA_PASS).orEmpty())
            b.cbRemember.isChecked =
                intent.getBooleanExtra(EXTRA_REMEMBER, true)
        }

        b.etAddress.doAfterTextChanged {
            lastProbe = null
            ui.removeCallbacks(probeTask)
            if ((it?.length ?: 0) >= 7) ui.postDelayed(probeTask, 700)
            else b.tvProbe.setText(R.string.probe_idle)
        }

        b.btnSave.setOnClickListener { submit() }
        b.tvFindLan.setOnClickListener {
            discoverLauncher.launch(Intent(this, DiscoveryActivity::class.java))
        }

        // 进来先探一次（地址框里已经有历史地址时）
        if (b.etAddress.text?.isNotBlank() == true) ui.postDelayed(probeTask, 400)
    }

    /** 编辑模式下的标题/副标题/按钮：需要登录的叫「重新登录」，不需要的叫「修改应用」 */
    private fun applyEditChrome(type: AppType) {
        val needLogin = type.login != LoginKind.NONE
        b.tvTitle.setText(if (needLogin) R.string.relogin_title else R.string.edit_title)
        b.tvSub.setText(if (needLogin) R.string.relogin_sub else R.string.edit_sub)
        b.btnSave.setText(if (needLogin) R.string.action_login else R.string.save)
    }

    private fun startProbe() {
        val raw = b.etAddress.text?.toString()?.trim().orEmpty()
        val base = Net.normalize(raw)
        if (base.isEmpty()) return
        if (base == probedFor && lastProbe != null) return
        b.tvProbe.setText(R.string.probe_busy)
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { AppProbe.probe(base) }
            if (isFinishing || isDestroyed) return@launch
            if (Net.normalize(b.etAddress.text?.toString()?.trim().orEmpty()) != base) return@launch
            probedFor = base
            lastProbe = r
            if (editId != null && r != null) applyEditChrome(r.type)
            b.tvProbe.text = if (r == null) {
                getString(R.string.probe_fail)
            } else {
                getString(R.string.probe_ok, r.type.label) + "\n" + r.detail
            }
        }
    }

    private fun submit() {
        if (busy) return
        val base = Net.normalize(b.etAddress.text?.toString()?.trim().orEmpty())
        val user = b.etUser.text?.toString()?.trim().orEmpty()
        val pass = b.etPass.text?.toString().orEmpty()
        val remember = b.cbRemember.isChecked
        if (base.isEmpty()) return err("请填服务器地址")

        setBusy(true)
        lifecycleScope.launch {
            try {
                val probe = lastProbe?.takeIf { probedFor == base }
                    ?: withContext(Dispatchers.IO) { AppProbe.probe(base) }
                if (isFinishing) return@launch
                val type = probe?.type ?: AppType.GENERIC
                val name = if (editName.isNotBlank()) editName else (probe?.name ?: type.label)

                var entry = when (type.login) {
                    LoginKind.NONE -> {
                        // 这类系统（游戏厅 / 通用网页）没有统一登录接口：直接打开网页
                        AppEntry(typeKey = type.key, name = name, base = base)
                    }
                    LoginKind.TOKEN -> {
                        if (user.isEmpty()) return@launch err("请填账号")
                        if (pass.isEmpty()) return@launch err("请填密码")
                        val r = withContext(Dispatchers.IO) { Net.loginZupu(base, user, pass) }
                        val role = runCatching {
                            org.json.JSONObject(r.userJson).optString("role")
                        }.getOrDefault("")
                        AppEntry(
                            typeKey = type.key,
                            name = name,
                            base = base,
                            user = user,
                            pass = if (remember) pass else "",
                            remember = remember,
                            token = r.token,
                            userJson = r.userJson,
                            uid = r.uid,
                            roleName = role
                        )
                    }
                    LoginKind.COOKIE -> {
                        if (user.isEmpty()) return@launch err("请填账号")
                        if (pass.isEmpty()) return@launch err("请填密码")
                        val cookies = withContext(Dispatchers.IO) {
                            Net.webLogin(base, AppProbe.loginPath(type), user, pass)
                        }
                        Net.applyCookies(base + "/", cookies)
                        AppEntry(
                            typeKey = type.key,
                            name = name,
                            base = base,
                            user = user,
                            pass = if (remember) pass else "",
                            remember = remember
                        )
                    }
                }

                // 编辑模式：沿用原来的 id 和名字，保存后是"替换"不是"新增"
                if (editId != null) entry = entry.copy(id = editId!!, name = name)

                Prefs.addAddress(this@AddAppActivity, base)

                setResult(
                    Activity.RESULT_OK,
                    Intent().putExtra(EXTRA_ENTRY, entry.toJson().toString())
                )
                finish()
            } catch (e: Exception) {
                err(e.message ?: "登录失败")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun setBusy(v: Boolean) {
        busy = v
        b.progress.visibility = if (v) View.VISIBLE else View.GONE
        b.btnSave.isEnabled = !v
        if (v) b.tvError.visibility = View.GONE
    }

    private fun err(msg: String) {
        b.tvError.text = msg
        b.tvError.visibility = View.VISIBLE
        setBusy(false)
    }

    companion object {
        const val EXTRA_ENTRY = "entry"
        const val EXTRA_EDIT_ID = "edit_id"
        const val EXTRA_NAME = "name"
        const val EXTRA_BASE = "base"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val EXTRA_REMEMBER = "remember"
        const val EXTRA_TYPE = "type"
    }
}
