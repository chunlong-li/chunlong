package com.chunlong.app

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LoginResult(val token: String, val userJson: String, val userName: String, val uid: Long)

object Net {

    /** 由 Activity 在启动时从设置里同步过来：true = 信任自签名证书 */
    @Volatile
    var allowSelfSigned: Boolean = true

    private val strictClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 自建服务几乎都是自签证书：只在这类地址上用（用户可在设置里关掉） */
    private val permissiveClient: OkHttpClient by lazy {
        val tm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    val client: OkHttpClient
        get() = if (allowSelfSigned) permissiveClient else strictClient

    /** 探测用短超时：识别类型时别卡住 */
    private val strictProbe: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val permissiveProbe: OkHttpClient by lazy {
        val tm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val ctx = javax.net.ssl.SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val probeClient: OkHttpClient
        get() = if (allowSelfSigned) permissiveProbe else strictProbe

    private val fastClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(300, TimeUnit.MILLISECONDS)
        .readTimeout(800, TimeUnit.MILLISECONDS)
        .build()

    private fun jsonBody(o: JSONObject) = o.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    fun normalize(input: String): String {
        var s = input.trim()
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        return s.trimEnd('/')
    }

    /** 从错误体里抠一句人话：兼容 {"error":"x"} 和 {"error":{"message":"x"}} */
    fun errorText(text: String, code: Int): String {
        val msg = runCatching {
            val o = JSONObject(text)
            when (val e = o.opt("error")) {
                is JSONObject -> e.optString("message")
                else -> e?.toString().orEmpty()
            }
        }.getOrDefault("")
        return msg.ifBlank { "请求失败（HTTP $code）" }
    }

    // ───────────── 族谱 1.x：token 登录 ─────────────

    fun loginZupu(baseUrl: String, user: String, pass: String): LoginResult {
        val body = jsonBody(JSONObject().put("username", user).put("password", pass))
        val req = Request.Builder().url("${baseUrl.trimEnd('/')}/api/auth/login").post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(errorText(text, resp.code))
            val json = JSONObject(text)
            val token = json.optString("token")
            if (token.isBlank()) throw IllegalStateException("登录失败：没有返回 token")
            val userObj = json.optJSONObject("user")
            return LoginResult(
                token = token,
                userJson = userObj?.toString() ?: "{}",
                userName = userObj?.optString("username").orEmpty().ifBlank { user },
                uid = userObj?.optLong("id", 0L) ?: 0L
            )
        }
    }

    // ───────────── Cookie 登录（记工 / 知识库 / 族谱 2.0）─────────────

    /**
     * 用系统自己的登录接口换会话 Cookie。返回 Set-Cookie 原文，交给 [applyCookies] 写进 WebView。
     * 拆成两步是因为 CookieManager 要在主线程写，而网络请求必须在后台。
     */
    fun webLogin(baseUrl: String, path: String, user: String, pass: String): List<String> {
        val base = baseUrl.trimEnd('/')
        val body = jsonBody(JSONObject().put("username", user).put("password", pass))
        val req = Request.Builder().url(base + path).post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException(errorText(text, resp.code))
            return resp.headers("Set-Cookie")
        }
    }

    /** 把登录拿到的 Set-Cookie 写进 WebView 共用的 Cookie 池（**必须在主线程调用**） */
    fun applyCookies(url: String, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val cm = CookieManager.getInstance()
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim()
            if (pair.isBlank() || !pair.contains('=')) continue
            val path = Regex("(?i)\\bpath=([^;]+)").find(raw)?.groupValues?.get(1)?.trim() ?: "/"
            cm.setCookie(url, "$pair; Path=$path")
        }
        cm.flush()
    }

    // ───────────── 类型识别用的小探测 ─────────────

    /** 首页 <title>；拿不到给空串 */
    fun fetchTitle(baseUrl: String): String {
        return try {
            val req = Request.Builder().url(baseUrl.trimEnd('/') + "/").get().build()
            probeClient.newCall(req).execute().use { r ->
                val html = r.body?.string().orEmpty()
                Regex("<title[^>]*>(.*?)</title>", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.get(1)?.trim().orEmpty()
            }
        } catch (e: Exception) {
            ""
        }
    }

    /** /api/meta（族谱 2.0 有）；拿不到给 null */
    fun fetchMeta(baseUrl: String): JSONObject? {
        return try {
            val req = Request.Builder().url(baseUrl.trimEnd('/') + "/api/meta").get().build()
            probeClient.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) return null
                runCatching { JSONObject(text) }.getOrNull()
            }
        } catch (e: Exception) {
            null
        }
    }

    // ───────────── 局域网发现（UDP 广播 + 端口扫描兜底）─────────────

    private fun probe(host: String, port: Int): String? = try {
        val req = Request.Builder().url("http://$host:$port/health").get().build()
        fastClient.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            if (r.isSuccessful && body.contains("ok", ignoreCase = true)) "$host:$port" else null
        }
    } catch (e: Exception) {
        null
    }

    private val FAST_PORTS = intArrayOf(8080, 8888, 8090, 8900, 8910)

    /** 服务端广播端口（族谱 1.3.16+ 会应答）；多实例时可能占用相邻端口 */
    val DISCOVER_PORTS = intArrayOf(45789, 45790, 45791)
    private const val DISCOVER_MAGIC = "ZUPU_DISCOVER"

    suspend fun discoverBroadcast(timeoutMs: Long = 2000): List<String> = withContext(Dispatchers.IO) {
        val found = java.util.Collections.synchronizedList(ArrayList<String>())
        var socket: java.net.DatagramSocket? = null
        try {
            socket = java.net.DatagramSocket()
            socket.broadcast = true
            val payload = DISCOVER_MAGIC.toByteArray()
            val targets = arrayListOf(java.net.InetAddress.getByName("255.255.255.255"))
            localBroadcastAddresses().forEach { targets.add(it) }
            for (t in targets) {
                for (dp in DISCOVER_PORTS) {
                    runCatching {
                        socket.send(java.net.DatagramPacket(payload, payload.size, t, dp))
                    }
                }
            }
            socket.soTimeout = 300
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                val pkt = java.net.DatagramPacket(buf, buf.size)
                try {
                    socket.receive(pkt)
                } catch (e: java.net.SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    break
                }
                val ip = pkt.address.hostAddress ?: continue
                val text = String(pkt.data, 0, pkt.length)
                val port = runCatching { JSONObject(text).optInt("port", 8080) }.getOrDefault(8080)
                val hit = "$ip:$port"
                if (!found.contains(hit)) found.add(hit)
            }
        } catch (e: Exception) {
            // 广播被系统限制 → 交给端口扫描
        } finally {
            runCatching { socket?.close() }
        }
        sortFound(found)
    }

    private fun localBroadcastAddresses(): List<java.net.InetAddress> = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
            .filterIsInstance<java.net.Inet4Address>()
    } catch (e: Exception) {
        emptyList()
    }

    /** 扫描当前 /24 网段的常用端口 */
    suspend fun discoverLan(onFound: (List<String>) -> Unit = {}): List<String> = withContext(Dispatchers.IO) {
        val prefix = localIpv4Prefix() ?: return@withContext emptyList()
        val found = java.util.Collections.synchronizedList(ArrayList<String>())
        coroutineScope {
            (1..254).map { i ->
                async {
                    val host = "$prefix.$i"
                    for (port in FAST_PORTS) {
                        val hit = probe(host, port) ?: continue
                        if (found.contains(hit)) continue
                        found.add(hit)
                        val snap = sortFound(found.toList())
                        withContext(Dispatchers.Main) { onFound(snap) }
                    }
                }
            }.awaitAll()
        }
        sortFound(found.toList())
    }

    fun sortFound(list: List<String>): List<String> = list.sortedWith(
        compareBy({ hostNum(it) }, { it.substringAfterLast(":").toIntOrNull() ?: 0 })
    )

    private fun hostNum(addr: String): Long {
        val ip = addr.substringBeforeLast(":")
        val p = ip.split(".")
        if (p.size != 4) return 0
        return p.fold(0L) { acc, x -> acc * 256 + (x.toIntOrNull() ?: 0) }
    }

    private fun localIpv4Prefix(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .map { it.hostAddress ?: "" }
            .firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
            ?.substringBeforeLast('.')
    } catch (e: Exception) {
        null
    }
}
