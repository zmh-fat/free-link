package com.aibrowser.app.vision

import android.graphics.Bitmap
import java.util.Locale

/**
 * 把一张图片 + 检测结果，写成一段给 AI 看的文字。
 *
 * 3.7-flash 这类模型没有视觉能力，所以「看图」这件事由本地 YOLO 完成，
 * 产出的描述就是 AI 唯一能看到的东西 —— 所以既要给足信息，也要说清局限，
 * 免得模型对着几个标签编故事。
 */
object ImageDescribe {

    fun describe(src: Bitmap, detections: List<Detection>): String {
        val sb = StringBuilder()
        sb.append("【用户发来一张照片】\n")
        sb.append("尺寸：").append(src.width).append("×").append(src.height)
        sb.append(if (src.height > src.width * 1.15f) "（竖图）"
        else if (src.width > src.height * 1.15f) "（横图）" else "（接近方形）")
        sb.append("\n")
        sb.append("画面亮度：").append(brightness(src)).append("\n")
        sb.append("主色调：").append(dominantHue(src)).append("\n\n")

        if (detections.isEmpty()) {
            sb.append("本地物体检测（YOLOv8n）没有识别出常见物体。\n")
            sb.append("可能是：画面里没有 COCO 那 80 类东西（比如文字、风景、抽象图案），\n")
            sb.append("或者物体太小/太暗。\n")
        } else {
            sb.append("本地物体检测（YOLOv8n，80 类 COCO）识别到 ").append(detections.size).append(" 个物体：\n")
            detections.groupBy { it.labelCn }.forEach { (label, list) ->
                sb.append("- ").append(label)
                if (list.size > 1) sb.append(" ×").append(list.size)
                sb.append("：")
                sb.append(
                    list.mapIndexed { i, d ->
                        val where = d.where()
                        val conf = String.format(Locale.US, "%.0f%%", d.score * 100)
                        (if (list.size > 1) "第${i + 1}个 " else "") +
                                (if (where.isEmpty()) "占据画面主体" else where) + "（置信度 $conf）"
                    }.joinToString("；")
                )
                sb.append("\n")
            }
        }
        sb.append("\n说明：以上是本地检测的结果，只包含「什么物体、大致在哪个位置、有多大」，")
        sb.append("不包含画面里的文字内容、颜色细节、表情、氛围这些信息。")
        sb.append("如果用户问的是这些，请如实说明你只能看到物体列表，并请用户补充描述。")
        return sb.toString()
    }

    // ------------------------------------------------------------------ 图像统计

    private fun brightness(bmp: Bitmap): String {
        val small = Bitmap.createScaledBitmap(bmp, 32, 32, false)
        var sum = 0L
        val px = IntArray(32 * 32)
        small.getPixels(px, 0, 32, 0, 0, 32, 32)
        px.forEach { p ->
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += (r * 299 + g * 587 + b * 114) / 1000
        }
        val avg = sum.toFloat() / px.size
        return when {
            avg < 60 -> "偏暗（平均亮度 %.0f/255）".format(avg)
            avg > 200 -> "很亮（平均亮度 %.0f/255）".format(avg)
            else -> "正常（平均亮度 %.0f/255）".format(avg)
        }
    }

    private fun dominantHue(bmp: Bitmap): String {
        val small = Bitmap.createScaledBitmap(bmp, 32, 32, false)
        val px = IntArray(32 * 32)
        small.getPixels(px, 0, 32, 0, 0, 32, 32)
        val buckets = FloatArray(6)
        val names = arrayOf("偏红", "偏橙黄", "偏绿", "偏青", "偏蓝", "偏紫粉")
        var gray = 0
        px.forEach { p ->
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            if (max - min < 24 || max < 30) {
                gray++
                return@forEach
            }
            val h = when (max) {
                r -> ((g - b).toFloat() / (max - min) + 6f) % 6f
                g -> (b - r).toFloat() / (max - min) + 2f
                else -> (r - g).toFloat() / (max - min) + 4f
            }
            buckets[((h).toInt()).coerceIn(0, 5)] += 1f
        }
        if (gray > px.size * 0.6f) return "接近黑白 / 灰"
        val idx = buckets.indices.maxByOrNull { buckets[it] } ?: return "不明显"
        return names[idx] + "调"
    }
}
