package com.chunlong.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.chunlong.app.databinding.ActivityDiscoveryBinding
import kotlinx.coroutines.launch

/** 局域网发现：UDP 广播（秒回）+ 常用端口扫描兜底，点一个填回地址 */
class DiscoveryActivity : AppCompatActivity() {

    private lateinit var b: ActivityDiscoveryBinding
    private val items = ArrayList<String>()
    private val endpoints = ArrayList<String>()
    private lateinit var adapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDiscoveryBinding.inflate(layoutInflater)
        setContentView(b.root)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        b.list.adapter = adapter
        b.btnBack.setOnClickListener { finish() }
        b.list.setOnItemClickListener { _, _, position, _ ->
            val addr = endpoints.getOrNull(position) ?: return@setOnItemClickListener
            setResult(Activity.RESULT_OK, Intent().putExtra("address", addr))
            finish()
        }

        b.tvHint.text = getString(R.string.discovering)

        lifecycleScope.launch {
            Net.discoverBroadcast(2000).forEach { add(it) }
            render("广播找到 ${endpoints.size} 个，继续扫端口…")
            val scanned = Net.discoverLan { snap ->
                snap.forEach { add(it) }
                render("已找到 ${endpoints.size} 个")
            }
            scanned.forEach { add(it) }
            b.pb.visibility = View.GONE
            render(
                if (endpoints.isEmpty()) getString(R.string.discover_empty)
                else "共找到 ${endpoints.size} 个，点一个填回添加页"
            )
        }
    }

    private fun add(ep: String) {
        if (ep.isBlank() || endpoints.contains(ep)) return
        endpoints.add(ep)
        items.add(ep)
        adapter.notifyDataSetChanged()
    }

    private fun render(hint: String) {
        b.tvHint.text = hint
    }
}
