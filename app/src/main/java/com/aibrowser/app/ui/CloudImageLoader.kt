package com.aibrowser.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import java.net.URL

/** Ocean 云端截图加载：内存缓存 + 线程池 + 全屏预览。 */
object CloudImageLoader {
    private val cache = LruCache<String, Bitmap>(4)
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String, iv: ImageView) {
        if (url.isBlank()) return
        cache.get(url)?.let { iv.setImageBitmap(it); return }
        if (failed.contains(url)) return
        Thread {
            val bmp = runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (bmp != null) {
                cache.put(url, bmp)
                main.post { runCatching { iv.setImageBitmap(bmp) } }
            } else {
                failed.add(url)
                main.post {
                    runCatching {
                        iv.background = null
                        iv.setPadding(24, 24, 24, 24)
                        iv.setImageResource(android.R.drawable.ic_menu_gallery)
                    }
                }
            }
        }.start()
    }

    fun preview(ctx: Context, url: String) {
        val d = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = android.widget.FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
        val iv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { d.dismiss() }
        }
        box.addView(iv)
        box.addView(TextView(ctx).apply {
            text = "点击任意处关闭"
            setTextColor(0x99FFFFFF.toInt())
            textSize = 12f
            gravity = Gravity.CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.BOTTOM; bottomMargin = 48 }
        })
        d.setContentView(box)
        d.show()
        val cached = cache.get(url)
        if (cached != null) iv.setImageBitmap(cached)
        else Thread {
            val bmp = runCatching { URL(url).openStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (bmp != null) {
                cache.put(url, bmp)
                main.post { runCatching { if (d.isShowing) iv.setImageBitmap(bmp) } }
            }
        }.start()
    }
}
