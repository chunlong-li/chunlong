package com.chunlong.app

import android.content.Context
import android.webkit.CookieManager
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** 一条下载记录（跨应用共用） */
data class DownloadRecord(
    val id: String = UUID.randomUUID().toString(),
    val appId: String = "",
    val appName: String = "",
    val url: String = "",
    val fileName: String = "download.bin",
    val mime: String = "",
    val total: Long = -1L,
    val done: Long = 0L,
    val status: String = STATUS_RUNNING,
    val error: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    val running get() = status == STATUS_RUNNING
    val doneOk get() = status == STATUS_DONE

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("appId", appId).put("appName", appName).put("url", url)
        .put("fileName", fileName).put("mime", mime).put("total", total).put("done", done)
        .put("status", status).put("error", error).put("createdAt", createdAt)

    companion object {
        const val STATUS_RUNNING = "running"
        const val STATUS_DONE = "done"
        const val STATUS_FAILED = "failed"

        fun fromJson(o: JSONObject) = DownloadRecord(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            appId = o.optString("appId"),
            appName = o.optString("appName"),
            url = o.optString("url"),
            fileName = o.optString("fileName").ifBlank { "download.bin" },
            mime = o.optString("mime"),
            total = o.optLong("total", -1L),
            done = o.optLong("done", 0L),
            status = o.optString("status", STATUS_FAILED),
            error = o.optString("error"),
            createdAt = o.optLong("createdAt", 0L)
        )
    }
}

/** 下载记录与文件的存取（SharedPreferences 里一段 JSON + filesDir/downloads 下的文件） */
object DownloadStore {
    private const val F = "chunlong_downloads"
    private const val K = "records"

    private fun sp(c: Context) = c.getSharedPreferences(F, Context.MODE_PRIVATE)

    fun dir(c: Context): File = File(c.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    fun fileFor(c: Context, r: DownloadRecord): File = File(dir(c), r.id + "_" + r.fileName)

    /** 原始记录（不加工）：下载线程写进度用的就是这个，别在这里动状态 */
    fun records(c: Context): MutableList<DownloadRecord> {
        val raw = sp(c).getString(K, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<DownloadRecord>(arr.length())
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(DownloadRecord.fromJson(it)) }
            out.sortedByDescending { it.createdAt }.toMutableList()
        }.getOrElse { mutableListOf() }
    }

    /** 给界面看的记录：进程重启后还挂在 RUNNING 的，其实已经断了 */
    fun recordsForDisplay(c: Context): MutableList<DownloadRecord> =
        records(c).map {
            if (it.status == DownloadRecord.STATUS_RUNNING) it.copy(status = DownloadRecord.STATUS_FAILED, error = "已中断")
            else it
        }.toMutableList()

    fun save(c: Context, list: List<DownloadRecord>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp(c).edit().putString(K, arr.toString()).apply()
    }

    fun upsert(c: Context, r: DownloadRecord) {
        val list = records(c).filterNot { it.id == r.id }.toMutableList()
        list.add(r)
        save(c, list)
    }

    fun remove(c: Context, id: String) {
        val list = records(c)
        list.firstOrNull { it.id == id }?.let { fileFor(c, it).delete() }
        save(c, list.filterNot { it.id == id })
    }
}

/** 下载执行：支持断点续传（Range）、失败自动重试、临时文件保留 */
object Downloader {
    private val exec = Executors.newFixedThreadPool(3)
    private const val MAX_ATTEMPTS = 3

    /** 从 Content-Disposition / URL 里猜个文件名 */
    fun guessName(url: String, disposition: String?): String {
        var name = ""
        if (!disposition.isNullOrBlank()) {
            Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(disposition)?.let {
                name = runCatching { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrDefault("")
            }
            if (name.isBlank()) {
                Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(disposition)?.let {
                    name = it.groupValues[1]
                }
            }
        }
        if (name.isBlank()) {
            val path = runCatching { java.net.URI(url).path }.getOrNull().orEmpty()
            name = path.substringAfterLast('/')
            name = runCatching { java.net.URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
        }
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')
        if (name.isBlank()) name = "download.bin"
        if (name.length > 80) name = name.take(80)
        return name
    }

    fun enqueue(
        ctx: Context,
        appId: String,
        appName: String,
        url: String,
        disposition: String?,
        mime: String?,
        contentLength: Long
    ): DownloadRecord {
        val appCtx = ctx.applicationContext
        val rec = DownloadRecord(
            appId = appId,
            appName = appName,
            url = url,
            fileName = guessName(url, disposition),
            mime = mime.orEmpty(),
            total = contentLength,
            status = DownloadRecord.STATUS_RUNNING
        )
        DownloadStore.upsert(appCtx, rec)
        exec.execute { runWithRetry(appCtx, rec) }
        return rec
    }

    /** 失败/中断后继续下载：从本地文件已有大小接着下（服务端支持 Range 才真的续传） */
    fun resume(ctx: Context, rec: DownloadRecord): DownloadRecord {
        val appCtx = ctx.applicationContext
        val r = rec.copy(status = DownloadRecord.STATUS_RUNNING, error = "")
        DownloadStore.upsert(appCtx, r)
        exec.execute { runWithRetry(appCtx, r) }
        return r
    }

    private fun runWithRetry(appCtx: Context, rec: DownloadRecord) {
        var attempt = 0
        var lastErr: String? = null
        while (attempt < MAX_ATTEMPTS) {
            attempt++
            try {
                runOnce(appCtx, rec)
                return
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
                val part = DownloadStore.fileFor(appCtx, rec).length()
                DownloadStore.upsert(
                    appCtx,
                    rec.copy(
                        status = DownloadRecord.STATUS_RUNNING,
                        done = part,
                        error = "第 $attempt 次失败，正在重试…"
                    )
                )
                if (attempt < MAX_ATTEMPTS) runCatching { Thread.sleep(1000L * attempt) }
            }
        }
        val part = DownloadStore.fileFor(appCtx, rec).length()
        DownloadStore.upsert(
            appCtx,
            rec.copy(status = DownloadRecord.STATUS_FAILED, done = part, error = lastErr ?: "下载失败")
        )
    }

    private fun runOnce(appCtx: Context, rec: DownloadRecord) {
        val out = DownloadStore.fileFor(appCtx, rec)
        val have = if (out.exists()) out.length() else 0L
        val wantResume = have > 0

        val cookie = CookieManager.getInstance().getCookie(rec.url).orEmpty()
        val req = Request.Builder().url(rec.url).apply {
            if (cookie.isNotBlank()) header("Cookie", cookie)
            if (wantResume) header("Range", "bytes=$have-")
        }.build()

        Net.client.newCall(req).execute().use { resp ->
            var start = have
            if (resp.code == 416) {
                // 服务端说范围不合法：文件大概率已经下完整了
                DownloadStore.upsert(
                    appCtx,
                    rec.copy(done = have, total = have, status = DownloadRecord.STATUS_DONE, error = "")
                )
                return
            }
            val appended = resp.code == 206 && wantResume
            if (!appended) {
                // 服务端不支持 Range（回 200 全量）或本来就从 0 下 → 清掉重下
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                start = 0L
                runCatching { out.delete() }
                if (wantResume) {
                    DownloadStore.upsert(
                        appCtx,
                        rec.copy(done = 0, total = parseTotal(resp, 0, resp.body?.contentLength() ?: -1L),
                            error = "服务端不支持断点续传，已从头下载")
                    )
                }
            }

            val body = resp.body ?: throw IllegalStateException("空响应")
            val total = parseTotal(resp, start, body.contentLength())
            var done = start
            body.byteStream().use { input ->
                java.io.FileOutputStream(out, appended).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var lastSave = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastSave > 250) {
                            lastSave = now
                            DownloadStore.upsert(
                                appCtx,
                                rec.copy(done = done, total = total, status = DownloadRecord.STATUS_RUNNING, error = "")
                            )
                        }
                    }
                }
            }
            DownloadStore.upsert(
                appCtx,
                rec.copy(
                    done = done,
                    total = if (total > 0) total else done,
                    status = DownloadRecord.STATUS_DONE,
                    mime = rec.mime.ifBlank {
                        resp.header("Content-Type").orEmpty().substringBefore(';').trim()
                    },
                    error = ""
                )
            )
        }
    }

    /** 总大小：优先 Content-Range 的 /total，其次 Content-Length + 起始偏移 */
    private fun parseTotal(resp: Response, start: Long, len: Long): Long {
        resp.header("Content-Range")?.let { cr ->
            val t = cr.substringAfterLast('/').trim()
            if (t != "*") t.toLongOrNull()?.let { if (it > 0) return it }
        }
        if (resp.code == 206 && len > 0) return start + len
        return if (len > 0) len else -1L
    }
}
