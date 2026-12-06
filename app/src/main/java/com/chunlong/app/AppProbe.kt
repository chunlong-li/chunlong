package com.chunlong.app

/**
 * 填一个地址 → 猜这是哪个系统。
 *
 * 不靠用户选：先看 /api/meta（族谱 2.0 有），再看首页 <title>，都不像就当通用网页应用。
 * 识别只影响「能不能免登录」和图标颜色，识别错了也能照常打开。
 */
object AppProbe {

    data class Result(
        val type: AppType,
        val name: String,
        val detail: String
    )

    fun probe(rawAddress: String): Result? {
        val base = Net.normalize(rawAddress)
        if (base.isEmpty()) return null

        val meta = Net.fetchMeta(base)
        val title = Net.fetchTitle(base)
        val t = title.lowercase()

        val type = when {
            meta?.optString("contract") == "2.0" -> AppType.ZUPU2
            t.contains("族谱") -> AppType.ZUPU1
            t.contains("记工") -> AppType.JIGONG
            t.contains("知识库") -> AppType.KB
            t.contains("游戏厅") || t.contains("game hub") -> AppType.GAMEHUB
            else -> AppType.GENERIC
        }

        val detail = buildString {
            append("HTTP 可访问")
            if (title.isNotBlank()) append(" · 标题「").append(title).append("」")
            if (meta != null) append(" · /api/meta 有")
            if (type == AppType.GENERIC) append(" · 没认出来，按通用网页打开")
            if (title.isBlank() && meta == null) append(" · 页面没返回内容（可能端口/证书不对）")
        }

        return Result(type, suggestName(title, type), detail)
    }

    /** 用标题当默认名字：去掉「· xxx」「| xxx」这类后缀，最多 12 个字 */
    private fun suggestName(title: String, type: AppType): String {
        var s = title.trim()
        if (s.isBlank()) return type.label
        for (sep in listOf(" · ", "·", " | ", "|", " - ", "—")) {
            val i = s.indexOf(sep)
            if (i > 0) { s = s.substring(0, i).trim(); break }
        }
        s = s.trim().take(12)
        return s.ifBlank { type.label }
    }

    /** Cookie 登录的接口路径；TOKEN / NONE 返回空 */
    fun loginPath(type: AppType): String = when (type) {
        AppType.JIGONG -> "/api/login"
        AppType.KB -> "/api/kb/login"
        AppType.ZUPU2 -> "/api/auth/login"
        else -> ""
    }
}
