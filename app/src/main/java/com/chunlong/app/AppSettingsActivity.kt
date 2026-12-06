package com.chunlong.app

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.chunlong.app.databinding.ActivitySettingsBinding

/** 设置：应用名 / 悬浮箭头 / 返回键 / 检查更新 */
class AppSettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }
        b.tvVersion.text = "v" + runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("")

        refreshName()
        b.rowName.setOnClickListener { editName() }

        b.swHandle.isChecked = Prefs.handleOn(this)
        b.swHandle.setOnCheckedChangeListener { _, checked -> Prefs.setHandleOn(this, checked) }

        b.swInsecure.isChecked = Prefs.allowSelfSigned(this)
        b.swInsecure.setOnCheckedChangeListener { _, checked ->
            Prefs.setAllowSelfSigned(this, checked)
            Net.allowSelfSigned = checked
        }

        val modes = arrayOf("web", "exit")
        val labels = arrayOf(getString(R.string.back_web), getString(R.string.back_exit))
        b.spBackMode.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        b.spBackMode.setSelection(if (Prefs.backMode(this) == "exit") 1 else 0)
        b.spBackMode.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                Prefs.setBackMode(this@AppSettingsActivity, modes[position])
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        })

        b.rowUpdate.setOnClickListener {
            AppUpdate.check { info, err ->
                runOnUiThread {
                    if (info != null) AppUpdate.prompt(this, info)
                    else toast("检查更新失败：" + (err ?: "还没有发布更新包"))
                }
            }
        }
        b.tvAbout.text = getString(R.string.app_name) + " · 多应用壳\n" +
            "把族谱、记工、知识库、游戏厅收进同一个 App。\n" +
            "内网填 IP 就能连，映射到公网后在外面也能打开。\n" +
            "左侧箭头唤出菜单切换，地址与账号只填一次。"
    }

    private fun refreshName() {
        b.tvName.text = Prefs.appTitle(this)
    }

    private fun editName() {
        val input = EditText(this).apply {
            setText(Prefs.appTitle(this@AppSettingsActivity))
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(dp(18), dp(10), dp(18), dp(10))
            hint = getString(R.string.app_name)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_name)
            .setMessage(R.string.settings_name_note)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                Prefs.setAppTitle(this, input.text?.toString().orEmpty())
                refreshName()
            }
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
