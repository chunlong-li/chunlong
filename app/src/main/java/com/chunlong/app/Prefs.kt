package com.chunlong.app

import android.content.Context

/** 壳自己的设置：显示名、返回键、箭头位置、地址历史 */
object Prefs {
    private const val F = "chunlong"

    private fun sp(c: Context) = c.getSharedPreferences(F, Context.MODE_PRIVATE)

    /**
     * 应用显示名（用户可改）。没改过时用打包时的名字（resValue app_label），
     * 所以自己打包改名的版本，进 App 看到的也是自己那个名字。
     */
    fun appTitle(c: Context): String {
        val v = sp(c).getString("appTitle", "").orEmpty().trim()
        return v.ifBlank { c.getString(R.string.app_label) }
    }

    fun setAppTitle(c: Context, v: String) {
        // 存空串 = 恢复成打包时的名字
        sp(c).edit().putString("appTitle", v.trim().take(16)).apply()
    }

    /** 返回键：web=网页内后退优先；exit=再按一次退出 */
    fun backMode(c: Context) = sp(c).getString("backMode", "web") ?: "web"
    fun setBackMode(c: Context, v: String) { sp(c).edit().putString("backMode", v).apply() }

    /** 悬浮箭头的竖直位置（0~1，相对可用高度） */
    fun handleY(c: Context) = sp(c).getFloat("handleY", 0.5f)
    fun setHandleY(c: Context, v: Float) { sp(c).edit().putFloat("handleY", v.coerceIn(0.08f, 0.92f)).apply() }

    /**
     * 是否放行自签名证书。自建服务（族谱网关 :4440、游戏厅 :7777 …）基本都是自签证书，
     * 默认放行，否则 WebView 会直接白屏、OkHttp 探测也全失败。
     */
    fun allowSelfSigned(c: Context) = sp(c).getBoolean("allowSelfSigned", true)
    fun setAllowSelfSigned(c: Context, v: Boolean) { sp(c).edit().putBoolean("allowSelfSigned", v).apply() }

    /** 悬浮箭头是否常驻显示 */
    fun handleOn(c: Context) = sp(c).getBoolean("handleOn", true)
    fun setHandleOn(c: Context, v: Boolean) { sp(c).edit().putBoolean("handleOn", v).apply() }

    fun addresses(c: Context): List<String> =
        (sp(c).getString("addresses", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun addAddress(c: Context, addr: String) {
        if (addr.isBlank()) return
        val list = addresses(c).toMutableList()
        list.remove(addr)
        list.add(0, addr)
        sp(c).edit().putString("addresses", list.take(8).joinToString("\n")).apply()
    }

    /** 每个账号看过一次「赞助作者」弹窗 */
    fun sponsorSeen(c: Context, uid: Long) = sp(c).getBoolean("sponsorSeen:$uid", false)
    fun setSponsorSeen(c: Context, uid: Long) { sp(c).edit().putBoolean("sponsorSeen:$uid", true).apply() }
}
