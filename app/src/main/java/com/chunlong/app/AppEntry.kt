package com.chunlong.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 一个「应用」= 一台服务器上的一个系统 + 一套登录信息。
 * 新壳不绑定族谱：地址填什么、识别成什么类型，就按那个类型去登录和打开。
 */
enum class AppType(
    val key: String,
    val label: String,
    val letter: String,
    val color: Int,
    val login: LoginKind
) {
    ZUPU1("zupu1", "族谱系统", "族", 0xFF8B5E3C.toInt(), LoginKind.TOKEN),
    ZUPU2("zupu2", "族谱 2.0", "族", 0xFF6D4C41.toInt(), LoginKind.COOKIE),
    JIGONG("jigong", "记工", "工", 0xFF2F6BFF.toInt(), LoginKind.COOKIE),
    KB("kb", "家族知识库", "知", 0xFF10B981.toInt(), LoginKind.COOKIE),
    GAMEHUB("gamehub", "游戏厅", "游", 0xFFF59E0B.toInt(), LoginKind.NONE),
    GENERIC("generic", "网页应用", "网", 0xFF6B7280.toInt(), LoginKind.NONE);

    companion object {
        fun of(key: String?): AppType = values().firstOrNull { it.key == key } ?: GENERIC
    }
}

/** 登录方式：TOKEN=拿 token 注入 localStorage；COOKIE=登完把会话 Cookie 交给 WebView；NONE=不用登录 */
enum class LoginKind { TOKEN, COOKIE, NONE }

data class AppEntry(
    val id: String = UUID.randomUUID().toString(),
    val typeKey: String = AppType.GENERIC.key,
    val name: String,
    val base: String,
    val user: String = "",
    val pass: String = "",
    val remember: Boolean = true,
    val token: String = "",
    val userJson: String = "",
    val uid: Long = 0L,
    val roleName: String = "",
    val lastUsed: Long = 0L
) {
    val type: AppType get() = AppType.of(typeKey)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type.key)
        .put("name", name)
        .put("base", base)
        .put("user", user)
        .put("pass", if (remember) pass else "")
        .put("remember", remember)
        .put("token", token)
        .put("userJson", userJson)
        .put("uid", uid)
        .put("roleName", roleName)
        .put("lastUsed", lastUsed)

    companion object {
        fun fromJson(o: JSONObject) = AppEntry(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            typeKey = o.optString("type", AppType.GENERIC.key),
            name = o.optString("name").ifBlank { o.optString("base") },
            base = o.optString("base"),
            user = o.optString("user"),
            pass = o.optString("pass"),
            remember = o.optBoolean("remember", true),
            token = o.optString("token"),
            userJson = o.optString("userJson"),
            uid = o.optLong("uid", 0L),
            roleName = o.optString("roleName"),
            lastUsed = o.optLong("lastUsed", 0L)
        )
    }
}

/** 应用的持久化（SharedPreferences 里一段 JSON，量小、够用；不引数据库） */
object AppStore {
    private const val F = "chunlong_apps"
    private const val K_APPS = "apps"
    private const val K_CURRENT = "current"

    private fun sp(c: Context) = c.getSharedPreferences(F, Context.MODE_PRIVATE)

    fun apps(c: Context): MutableList<AppEntry> {
        val raw = sp(c).getString(K_APPS, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<AppEntry>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(AppEntry.fromJson(it)) }
            }
            out
        }.getOrElse { mutableListOf() }
    }

    fun save(c: Context, list: List<AppEntry>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        sp(c).edit().putString(K_APPS, arr.toString()).apply()
    }

    fun upsert(c: Context, entry: AppEntry) {
        val list = apps(c)
        val i = list.indexOfFirst { it.id == entry.id }
        if (i >= 0) list[i] = entry else list.add(entry)
        save(c, list)
    }

    fun remove(c: Context, id: String) {
        val list = apps(c).filterNot { it.id == id }
        save(c, list)
        if (currentId(c) == id) setCurrent(c, "")
    }

    fun find(c: Context, id: String?): AppEntry? =
        if (id.isNullOrBlank()) null else apps(c).firstOrNull { it.id == id }

    fun currentId(c: Context) = sp(c).getString(K_CURRENT, "") ?: ""
    fun setCurrent(c: Context, id: String) {
        sp(c).edit().putString(K_CURRENT, id).apply()
    }
}
