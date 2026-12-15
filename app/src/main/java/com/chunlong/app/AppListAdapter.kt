package com.chunlong.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

/**
 * 切换面板里的应用列表。
 *
 * 排序：每行右侧有个「≡」把手，按住它拖动即可自定义顺序
 * （其它位置长按仍然是应用操作菜单，两者不冲突）。
 * 顺序持久化在 AppStore 里，就是数组本身的顺序。
 */
class AppListAdapter(
    private val ctx: Context,
    private val onOpen: (AppEntry) -> Unit,
    private val onActions: (AppEntry) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit
) : RecyclerView.Adapter<AppListAdapter.VH>() {

    private val items = ArrayList<AppEntry>()
    private var currentId: String? = null

    class VH(val row: LinearLayout, val handle: TextView) : RecyclerView.ViewHolder(row)

    fun submit(list: List<AppEntry>, current: String?) {
        items.clear()
        items.addAll(list)
        currentId = current
        notifyDataSetChanged()
    }

    fun setCurrent(current: String?) {
        currentId = current
        notifyDataSetChanged()
    }

    fun move(from: Int, to: Int): Boolean {
        if (from == to || from !in items.indices || to !in items.indices) return false
        val e = items.removeAt(from)
        items.add(to, e)
        notifyItemMoved(from, to)
        return true
    }

    /** 当前顺序（拖完后按这个存盘） */
    fun ordered(): List<AppEntry> = items.toList()

    fun entryAt(pos: Int): AppEntry? = items.getOrNull(pos)

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val dp = ctx.resources.displayMetrics.density

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }

        val icon = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 17f
            setBackgroundResource(R.drawable.bg_icon)
            layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt())
            tag = "icon"
        }
        row.addView(icon)

        val name = TextView(ctx).apply {
            setTextColor(0xFFF2E9DB.toInt())
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            tag = "name"
        }
        val sub = TextView(ctx).apply {
            setTextColor(0xFFA69885.toInt())
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (2 * dp).toInt(), 0, 0)
            tag = "sub"
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = (12 * dp).toInt() }
        }
        col.addView(name)
        col.addView(sub)
        row.addView(col)

        val mark = TextView(ctx).apply {
            textSize = 16f
            setTextColor(0xFF7A6A56.toInt())
            tag = "mark"
        }
        row.addView(mark)

        val handle = TextView(ctx).apply {
            text = "≡"
            textSize = 20f
            setTextColor(0xFF7A6A56.toInt())
            gravity = Gravity.CENTER
            contentDescription = ctx.getString(R.string.action_drag)
            setPadding((10 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
            isClickable = true
            isFocusable = true
        }
        row.addView(handle)

        return VH(row, handle)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = items.getOrNull(position) ?: return
        val row = holder.row
        val icon = row.findViewWithTag<TextView>("icon")
        val name = row.findViewWithTag<TextView>("name")
        val sub = row.findViewWithTag<TextView>("sub")
        val mark = row.findViewWithTag<TextView>("mark")

        icon?.text = e.type.letter
        icon?.backgroundTintList = ColorStateList.valueOf(e.type.color)
        name?.text = e.name
        sub?.text = if (e.user.isNotBlank()) {
            e.type.label + " · " + e.user
        } else {
            e.base.removePrefix("http://").removePrefix("https://").trimEnd('/')
        }

        val isCurrent = e.id == currentId
        mark?.text = if (isCurrent) "✓" else "›"
        mark?.setTextColor(if (isCurrent) 0xFF10B981.toInt() else 0xFF7A6A56.toInt())
        row.background = ContextCompat.getDrawable(
            ctx, if (isCurrent) R.drawable.bg_app_row_current else R.drawable.bg_app_row
        )

        row.setOnClickListener { onOpen(e) }
        row.setOnLongClickListener { onActions(e); true }

        // 只有「≡」能起拖，避免和长按菜单打架
        holder.handle.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onStartDrag(holder)
            }
            false
        }
        holder.handle.setOnClickListener { /* 把点击吃掉，别让它当成打开应用 */ }
    }
}
