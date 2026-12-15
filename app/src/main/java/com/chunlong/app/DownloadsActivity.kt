package com.chunlong.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.chunlong.app.databinding.ActivityDownloadsBinding
import java.io.File

/** 下载管理：所有应用的下载都在这里，按「有下载过的应用」分页（顶部标签） */
class DownloadsActivity : AppCompatActivity() {

    private lateinit var b: ActivityDownloadsBinding
    private val ui = Handler(Looper.getMainLooper())
    private var selectedApp: String? = null      // null = 全部
    private var lastSignature = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDownloadsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }
        refresh(force = true)
    }

    override fun onResume() {
        super.onResume()
        refresh(force = true)
        ui.postDelayed(poll, 700)
    }

    override fun onPause() {
        ui.removeCallbacks(poll)
        super.onPause()
    }

    private val poll = object : Runnable {
        override fun run() {
            refresh(force = false)
            ui.postDelayed(this, 700)
        }
    }

    private fun refresh(force: Boolean) {
        val records = DownloadStore.recordsForDisplay(this)
        // 哪些应用下载过东西（只有这些出标签）
        val appsWithDownloads = records.map { it.appName }.filter { it.isNotBlank() }.distinct()
        if (selectedApp != null && selectedApp !in appsWithDownloads) selectedApp = null

        val sig = buildString {
            append(selectedApp).append('|')
            records.forEach { append(it.id).append(it.status).append(it.done / 4096).append(';') }
        }
        if (!force && sig == lastSignature) return
        lastSignature = sig

        buildChips(appsWithDownloads)

        val filtered = if (selectedApp == null) records else records.filter { it.appName == selectedApp }
        b.listBox.removeAllViews()
        b.tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        for (r in filtered) b.listBox.addView(rowFor(r))
    }

    private fun buildChips(apps: List<String>) {
        b.chipRow.removeAllViews()
        if (apps.isEmpty()) return
        addChip(null, getString(R.string.downloads_all))
        apps.forEach { addChip(it, it) }
    }

    private fun addChip(app: String?, label: String) {
        val on = selectedApp == app
        val tv = TextView(this).apply {
            text = label
            textSize = 14f
            setPadding(dp(16), dp(7), dp(16), dp(7))
            setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF374151.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (on) 0xFF2F6BFF.toInt() else 0xFFE5E7EB.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                selectedApp = app
                lastSignature = ""
                refresh(force = true)
            }
        }
        b.chipRow.addView(tv)
    }

    private fun rowFor(r: DownloadRecord): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xFFFFFFFF.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        row.addView(TextView(this).apply {
            text = r.fileName
            textSize = 15f
            setTextColor(0xFF111827.toInt())
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        })

        val size = if (r.total > 0) formatSize(r.total) else if (r.done > 0) formatSize(r.done) else ""
        val sub = buildString {
            if (r.appName.isNotBlank()) append(r.appName).append(" · ")
            when (r.status) {
                DownloadRecord.STATUS_RUNNING -> {
                    val pct = if (r.total > 0) (r.done * 100 / r.total).toInt() else 0
                    append(getString(R.string.downloads_running, pct))
                    if (size.isNotEmpty()) append(" · ").append(size)
                }
                DownloadRecord.STATUS_FAILED -> {
                    append(getString(R.string.downloads_failed))
                    if (r.done > 0 && r.total > 0) append("（已下载 ").append(formatSize(r.done)).append(" / ").append(formatSize(r.total)).append("）")
                    else if (r.done > 0) append("（已下载 ").append(formatSize(r.done)).append("）")
                    if (r.error.isNotBlank()) append("：").append(r.error)
                }
                else -> append(size)
            }
        }
        row.addView(TextView(this).apply {
            text = sub
            textSize = 12f
            setTextColor(if (r.status == DownloadRecord.STATUS_FAILED) 0xFFDC2626.toInt() else 0xFF6B7280.toInt())
            setPadding(0, dp(4), 0, 0)
        })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        if (r.doneOk) {
            actions.addView(actionButton(getString(R.string.downloads_open), 0xFF2F6BFF.toInt()) {
                open(r)
            })
        } else if (r.status == DownloadRecord.STATUS_FAILED) {
            actions.addView(actionButton(getString(R.string.downloads_resume), 0xFF2F6BFF.toInt()) {
                Downloader.resume(this, r)
                lastSignature = ""
                refresh(force = true)
            })
        }
        actions.addView(actionButton(getString(R.string.downloads_delete), 0xFFDC2626.toInt()) {
            confirmDelete(r)
        })
        row.addView(actions)
        return row
    }

    private fun actionButton(text: String, color: Int, click: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(color)
            setPadding(dp(14), dp(6), dp(2), dp(6))
            setOnClickListener { click() }
        }

    private fun open(r: DownloadRecord) {
        val f = DownloadStore.fileFor(this, r)
        if (!f.exists()) {
            toast(getString(R.string.downloads_missing))
            DownloadStore.remove(this, r.id)
            refresh(force = true)
            return
        }
        val isApk = r.fileName.lowercase().endsWith(".apk")
        if (isApk && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("需要安装权限")
                .setMessage("请允许「安装未知应用」，再回来点打开。")
                .setPositiveButton("去设置") { _, _ ->
                    runCatching {
                        startActivity(
                            Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + packageName)
                            )
                        )
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        val uri = FileProvider.getUriForFile(this, packageName + ".fileprovider", f)
        val mime = when {
            isApk -> "application/vnd.android.package-archive"
            r.mime.isNotBlank() -> r.mime
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("没有能打开这个文件的应用")
        }
    }

    private fun confirmDelete(r: DownloadRecord) {
        AlertDialog.Builder(this)
            .setTitle(R.string.downloads_delete)
            .setMessage("删除后本地文件也会删掉，确定删除「${r.fileName}」？")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.downloads_delete) { _, _ ->
                DownloadStore.remove(this, r.id)
                lastSignature = ""
                refresh(force = true)
                toast(getString(R.string.downloads_deleted))
            }
            .show()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format("%.2f GB", bytes / 1048576.0 / 1024)
        bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) =
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
}
