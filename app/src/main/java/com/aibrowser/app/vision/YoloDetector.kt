package com.aibrowser.app.vision

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** 一个检测结果，坐标是相对原图的 0..1。 */
data class Detection(
    val label: String,
    val labelCn: String,
    val score: Float,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float
) {
    val left: Float get() = cx - w / 2f
    val top: Float get() = cy - h / 2f
    val right: Float get() = cx + w / 2f
    val bottom: Float get() = cy + h / 2f
    val area: Float get() = w * h

    /** 在画面里的位置描述。 */
    fun where(): String {
        val hor = when {
            cx < 0.34f -> "左侧"
            cx > 0.66f -> "右侧"
            else -> "中间"
        }
        val ver = when {
            cy < 0.34f -> "上方"
            cy > 0.66f -> "下方"
            else -> ""
        }
        val size = when {
            area > 0.30f -> "很大"
            area > 0.12f -> "较大"
            area < 0.02f -> "很小"
            else -> ""
        }
        return listOf(hor, ver, size).filter { it.isNotEmpty() }.joinToString("·")
    }
}

/**
 * 本地 YOLOv8n 物体检测。
 *
 * 模型是 assets/vision/model.tflite（80 类 COCO，int8 量化），
 * 所以输入可能是 UINT8 也可能是 FLOAT32，输出也可能是量化的 —— 这里全部按 tensor 描述自适应。
 */
class YoloDetector private constructor(
    private val interp: Interpreter,
    private val labels: List<String>,
    private val inputW: Int,
    private val inputH: Int,
    private val nchw: Boolean,
    private val floatInput: Boolean,
    private val inScale: Float,
    private val inZero: Int,
    private val outShape: IntArray,
    private val floatOutput: Boolean,
    private val outScale: Float,
    private val outZero: Int
) : Closeable {

    companion object {
        private const val MODEL = "vision/model.tflite"
        private const val LABELS = "vision/labels.txt"

        @Volatile
        private var cached: YoloDetector? = null

        /** 懒加载 + 复用，第一次调用会慢一点（约 200-500ms）。 */
        fun get(ctx: Context): YoloDetector {
            cached?.let { return it }
            return synchronized(this) {
                cached ?: build(ctx.applicationContext).also { cached = it }
            }
        }

        private fun build(ctx: Context): YoloDetector {
            val model = loadModelFile(ctx)
            val opts = Interpreter.Options().apply { setNumThreads(4) }
            val interp = Interpreter(model, opts)

            val inTensor = interp.getInputTensor(0)
            val inShape = inTensor.shape()          // e.g. [1,640,640,3]
            val nchw = inShape.size == 4 && inShape[1] == 3 && inShape[3] != 3
            val h = if (nchw) inShape[2] else inShape[1]
            val w = if (nchw) inShape[3] else inShape[2]
            val floatInput = inTensor.dataType() == DataType.FLOAT32

            val outTensor = interp.getOutputTensor(0)
            val outShape = outTensor.shape()
            val floatOutput = outTensor.dataType() == DataType.FLOAT32

            val labels = runCatching {
                ctx.assets.open(LABELS).bufferedReader().readLines().filter { it.isNotBlank() }
            }.getOrDefault(emptyList())

            return YoloDetector(
                interp, labels, w, h, nchw, floatInput,
                inTensor.quantizationParams().scale,
                inTensor.quantizationParams().zeroPoint,
                outShape, floatOutput,
                outTensor.quantizationParams().scale,
                outTensor.quantizationParams().zeroPoint
            )
        }

        private fun loadModelFile(ctx: Context): ByteBuffer {
            ctx.assets.openFd(MODEL).use { afd ->
                java.io.FileInputStream(afd.fileDescriptor).use { fis ->
                    val mapped = fis.channel.map(
                        java.nio.channels.FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.declaredLength
                    )
                    return mapped.order(ByteOrder.nativeOrder())
                }
            }
        }
    }

    // ------------------------------------------------------------------ 推理

    fun detect(src: Bitmap, confThreshold: Float = 0.35f, iouThreshold: Float = 0.45f): List<Detection> {
        val letterbox = letterbox(src)
        val input = buildInput(letterbox)
        val outBuffer = ByteBuffer.allocateDirect(
            outShape.fold(1) { a, b -> a * b } * if (floatOutput) 4 else 1
        ).order(ByteOrder.nativeOrder())

        interp.run(input, outBuffer)
        outBuffer.rewind()

        // 输出形状可能是 [1,84,8400] 或 [1,8400,84]
        val dims = outShape.drop(1)
        if (dims.size != 2) return emptyList()
        val channelsFirst = dims[0] < dims[1]
        val ch = if (channelsFirst) dims[0] else dims[1]
        val anchors = if (channelsFirst) dims[1] else dims[0]
        val classCount = ch - 4
        if (classCount <= 0) return emptyList()

        val raw = ArrayList<Detection>(64)
        fun valueAt(channel: Int, anchor: Int): Float {
            val idx = if (channelsFirst) channel * anchors + anchor else anchor * ch + channel
            return if (floatOutput) outBuffer.getFloat(idx * 4)
            else ((outBuffer.get(idx).toInt() and 0xFF) - outZero) * outScale
        }

        for (a in 0 until anchors) {
            var best = -1
            var bestScore = 0f
            for (c in 0 until classCount) {
                val s = valueAt(4 + c, a)
                if (s > bestScore) {
                    bestScore = s
                    best = c
                }
            }
            if (best < 0 || bestScore < confThreshold) continue
            val cx = valueAt(0, a) / inputW
            val cy = valueAt(1, a) / inputH
            val bw = valueAt(2, a) / inputW
            val bh = valueAt(3, a) / inputH
            if (bw <= 0 || bh <= 0) continue
            raw.add(
                Detection(
                    label = labels.getOrElse(best) { "obj$best" },
                    labelCn = CocoCn.of(labels.getOrElse(best) { "" }),
                    score = bestScore,
                    cx = cx.coerceIn(0f, 1f),
                    cy = cy.coerceIn(0f, 1f),
                    w = bw.coerceIn(0f, 1f),
                    h = bh.coerceIn(0f, 1f)
                )
            )
        }
        return nms(raw, iouThreshold).sortedByDescending { it.score }
    }

    // ------------------------------------------------------------------ 预处理

    /** 保持长宽比缩放到方形画布，空白填灰。 */
    private fun letterbox(src: Bitmap): Bitmap {
        val scale = minOf(inputW.toFloat() / src.width, inputH.toFloat() / src.height)
        val nw = (src.width * scale).toInt().coerceAtLeast(1)
        val nh = (src.height * scale).toInt().coerceAtLeast(1)
        val canvas = Bitmap.createBitmap(inputW, inputH, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(canvas)
        c.drawColor(android.graphics.Color.rgb(114, 114, 114))
        val scaled = Bitmap.createScaledBitmap(src, nw, nh, true)
        c.drawBitmap(scaled, ((inputW - nw) / 2).toFloat(), ((inputH - nh) / 2).toFloat(), null)
        return canvas
    }

    private fun buildInput(bmp: Bitmap): ByteBuffer {
        val pixels = IntArray(inputW * inputH)
        bmp.getPixels(pixels, 0, inputW, 0, 0, inputW, inputH)
        val size = inputW * inputH
        val buf = if (floatInput) {
            ByteBuffer.allocateDirect(size * 3 * 4).order(ByteOrder.nativeOrder())
        } else {
            ByteBuffer.allocateDirect(size * 3).order(ByteOrder.nativeOrder())
        }
        if (nchw) {
            for (ch in 0..2) {
                for (i in 0 until size) {
                    val p = pixels[i]
                    val v = when (ch) {
                        0 -> (p shr 16) and 0xFF
                        1 -> (p shr 8) and 0xFF
                        else -> p and 0xFF
                    }
                    if (floatInput) buf.putFloat(v / 255f)
                    else buf.put((v - 128).toByte())
                }
            }
        } else {
            for (i in 0 until size) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (floatInput) {
                    buf.putFloat(r / 255f); buf.putFloat(g / 255f); buf.putFloat(b / 255f)
                } else {
                    buf.put((r - 128).toByte()); buf.put((g - 128).toByte()); buf.put((b - 128).toByte())
                }
            }
        }
        buf.rewind()
        return buf
    }

    // ------------------------------------------------------------------ NMS

    private fun nms(items: List<Detection>, iouThreshold: Float): List<Detection> {
        val sorted = items.sortedByDescending { it.score }.toMutableList()
        val keep = ArrayList<Detection>()
        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0)
            keep.add(best)
            val it = sorted.iterator()
            while (it.hasNext()) {
                if (iou(best, it.next()) > iouThreshold) it.remove()
            }
        }
        return keep
    }

    private fun iou(a: Detection, b: Detection): Float {
        val x1 = maxOf(a.left, b.left)
        val y1 = maxOf(a.top, b.top)
        val x2 = minOf(a.right, b.right)
        val y2 = minOf(a.bottom, b.bottom)
        val inter = (x2 - x1).coerceAtLeast(0f) * (y2 - y1).coerceAtLeast(0f)
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }

    override fun close() {
        runCatching { interp.close() }
    }
}
