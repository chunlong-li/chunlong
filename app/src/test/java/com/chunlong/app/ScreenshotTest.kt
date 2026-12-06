package com.chunlong.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

/**
 * 用 Robolectric 的 native 渲染把界面真画出来，存成 PNG 供人眼验收（本机没有真机/模拟器）。
 * 产物在 /tmp/chunlong-shots 目录里
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {

    private fun shoot(activity: android.app.Activity, name: String, w: Int = 1080, h: Int = 2340) {
        val root: View = activity.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val dir = File("/tmp/chunlong-shots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun 空白页加菜单() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        shoot(a, "1-blank-home")
    }

    @Test
    fun 空白页_菜单收起后能看见悬浮箭头() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        a.onBackPressedDispatcher.onBackPressed()   // 关掉菜单
        ShadowLooper.idleMainLooper()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        shoot(a, "1b-home-with-handle")
    }

    @Test
    fun 有应用时的菜单() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        AppStore.save(
            a,
            mutableListOf(
                AppEntry(typeKey = AppType.ZUPU1.key, name = "族谱系统", base = "http://192.168.1.100:8080", user = "demo"),
                AppEntry(typeKey = AppType.JIGONG.key, name = "记工", base = "http://192.168.1.100:8910", user = "demo"),
                AppEntry(typeKey = AppType.KB.key, name = "家族知识库", base = "http://192.168.1.100:8090"),
                AppEntry(typeKey = AppType.GAMEHUB.key, name = "游戏厅", base = "http://192.168.1.100:8001")
            )
        )
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = c.get()
        c.pause()
        c.resume()
        ShadowLooper.idleMainLooper()
        shoot(act, "2-menu-with-apps")
    }

    @Test
    fun 添加应用页() {
        val a = Robolectric.buildActivity(AddAppActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        shoot(a, "3-add-app")
    }

    @Test
    fun 重新登录页_地址账号已填好() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val i = android.content.Intent(ctx, AddAppActivity::class.java).apply {
            putExtra(AddAppActivity.EXTRA_EDIT_ID, "app-1")
            putExtra(AddAppActivity.EXTRA_NAME, "族谱系统")
            putExtra(AddAppActivity.EXTRA_BASE, "http://192.168.1.100:8080")
            putExtra(AddAppActivity.EXTRA_USER, "demo")
            putExtra(AddAppActivity.EXTRA_PASS, "12345678")
        }
        val a = Robolectric.buildActivity(AddAppActivity::class.java, i).setup().get()
        ShadowLooper.idleMainLooper()
        shoot(a, "3b-relogin")
    }

    @Test
    fun 设置页() {
        val a = Robolectric.buildActivity(AppSettingsActivity::class.java).setup().get()
        shoot(a, "4-settings")
    }

    @Test
    fun 悬浮箭头特写() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val handle = a.findViewById<EdgeHandleView>(R.id.handle)
        val w = handle.width.coerceAtLeast(1) + 60
        val h = handle.height.coerceAtLeast(1)
        // 把箭头单独画到一张带页面背景的图上，方便看清半透明和外发光
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF7F3EC.toInt())
        handle.draw(canvas)
        val dir = File("/tmp/chunlong-shots").apply { mkdirs() }
        FileOutputStream(File(dir, "5-handle.png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
