package com.aibrowser.app.tools

import com.aibrowser.app.Brand

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 系统能力：拨号、短信、音量、亮度、手电筒、朗读、分享、设置页。
 *
 * 会让手机"做点什么"的操作都要求用户确认；只读的（设备信息、当前音量）不需要。
 */
class SystemTools(private val host: ToolHost) {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var torchOn = false
    private var torchId: String? = null

    private fun err(msg: String) = "错误：$msg"

    private fun activity() = host.activity

    private fun has(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity(), permission) == PackageManager.PERMISSION_GRANTED

    private suspend fun requestPermission(permission: String) {
        withContext(Dispatchers.Main) {
            runCatching {
                ActivityCompat.requestPermissions(activity(), arrayOf(permission), 9001)
            }
        }
    }

    // ------------------------------------------------------------------ 工具集合

    fun create(): List<AiTool> = listOf(
        deviceInfo(), dial(), call(), sendSms(), openSettings(), setVolume(), getVolume(),
        setBrightness(), flashlight(), speak(), vibrate(), share(), openUrl()
    )

    // ------------------------------------------------------------------ 只读

    private fun deviceInfo() = AiTool(
        name = "system_device_info",
        description = "查看这台手机的基本信息：型号、系统版本、屏幕尺寸、电量、当前音量。",
        parameters = P.obj(emptyMap()),
        summarize = { "查看设备信息" },
        executor = {
            val dm = activity().resources.displayMetrics
            val density = dm.density
            val wDp = (dm.widthPixels / density).toInt()
            val hDp = (dm.heightPixels / density).toInt()

            val battery = runCatching {
                val bm = activity().getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            }.getOrDefault(-1)

            val am = activity().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val musicMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val musicNow = am.getStreamVolume(AudioManager.STREAM_MUSIC)

            buildString {
                append("厂商/型号：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
                append("Android 版本：").append(Build.VERSION.RELEASE)
                append("（API ").append(Build.VERSION.SDK_INT).append("）\n")
                append("屏幕：").append(dm.widthPixels).append('x').append(dm.heightPixels)
                append(" 像素 / ").append(wDp).append('x').append(hDp).append(" dp\n")
                append("电量：").append(if (battery >= 0) "$battery%" else "未知").append('\n')
                append("媒体音量：").append(musicNow).append('/').append(musicMax).append('\n')
                append("无障碍服务：").append(if (DeviceTools.isReady()) "已开启" else "未开启")
            }
        }
    )

    private fun getVolume() = AiTool(
        name = "system_get_volume",
        description = "读取当前各音频通道的音量。",
        parameters = P.obj(emptyMap()),
        summarize = { "读取音量" },
        executor = {
            val am = activity().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            fun line(name: String, stream: Int): String {
                val max = am.getStreamMaxVolume(stream)
                val now = am.getStreamVolume(stream)
                return "$name：$now/$max（${if (max > 0) now * 100 / max else 0}%）"
            }
            listOf(
                line("媒体音量", AudioManager.STREAM_MUSIC),
                line("铃声音量", AudioManager.STREAM_RING),
                line("闹钟音量", AudioManager.STREAM_ALARM),
                line("通知音量", AudioManager.STREAM_NOTIFICATION),
                line("通话音量", AudioManager.STREAM_VOICE_CALL)
            ).joinToString("\n")
        }
    )

    // ------------------------------------------------------------------ 会改变状态

    private fun dial() = AiTool(
        name = "system_dial",
        description = "打开拨号盘并填入号码，由用户自己按下拨出键。这是最安全的打电话方式。",
        parameters = P.obj(
            mapOf("number" to P.str("电话号码")),
            listOf("number")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "拨打 " + it.optString("number") },
        executor = { args ->
            val number = Args.str(args, "number") ?: return@AiTool err("缺少 number 参数")
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching { activity().startActivity(intent) }.isSuccess
            if (ok) "已打开拨号盘并填入 $number，请用户自己确认拨出。" else err("无法打开拨号盘")
        }
    )

    private fun call() = AiTool(
        name = "system_call",
        description = "直接拨出电话。需要通话权限。",
        parameters = P.obj(
            mapOf("number" to P.str("电话号码")),
            listOf("number")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "直接拨打 " + it.optString("number") },
        executor = { args ->
            val number = Args.str(args, "number") ?: return@AiTool err("缺少 number 参数")
            if (!has(Manifest.permission.CALL_PHONE)) {
                requestPermission(Manifest.permission.CALL_PHONE)
                return@AiTool err("还没有通话权限，已经弹出授权请求。请让用户同意后再试一次。")
            }
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching { activity().startActivity(intent) }.isSuccess
            if (ok) "正在拨打 $number" else err("拨号失败")
        }
    )

    private fun sendSms() = AiTool(
        name = "system_send_sms",
        description = "发送一条短信。需要短信权限。",
        parameters = P.obj(
            mapOf(
                "number" to P.str("对方号码"),
                "text" to P.str("短信内容")
            ),
            listOf("number", "text")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "给 " + it.optString("number") + " 发短信：" + it.optString("text").take(30) },
        executor = { args ->
            val number = Args.str(args, "number") ?: return@AiTool err("缺少 number 参数")
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            if (!has(Manifest.permission.SEND_SMS)) {
                requestPermission(Manifest.permission.SEND_SMS)
                return@AiTool err("还没有短信权限，已经弹出授权请求。请让用户同意后再试一次。")
            }
            val ok = runCatching {
                @Suppress("DEPRECATION")
                val sm = android.telephony.SmsManager.getDefault()
                val parts = sm.divideMessage(text)
                if (parts.size > 1) sm.sendMultipartTextMessage(number, null, parts, null, null)
                else sm.sendTextMessage(number, null, text, null, null)
                true
            }.getOrElse { false }
            if (ok) "短信已发送给 $number" else err("短信发送失败，请确认号码是否正确")
        }
    )

    private fun openSettings() = AiTool(
        name = "system_open_settings",
        description = "打开系统设置里的某个页面：wifi、蓝牙、飞行模式、显示、声音、应用、电池、位置、日期时间、" +
                "无障碍、主页设置。",
        parameters = P.obj(
            mapOf(
                "page" to P.str(
                    "要打开的设置页",
                    enum = listOf(
                        "settings", "wifi", "bluetooth", "airplane", "display", "sound",
                        "apps", "battery", "location", "datetime", "accessibility", "home", "data"
                    )
                )
            ),
            listOf("page")
        ),
        readOnly = false,
        summarize = { "打开设置页：" + it.optString("page") },
        executor = { args ->
            val page = (Args.str(args, "page") ?: "settings").lowercase()
            val action = when (page) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound" -> Settings.ACTION_SOUND_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "datetime" -> Settings.ACTION_DATE_SETTINGS
                "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                "home" -> Settings.ACTION_HOME_SETTINGS
                "data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            val ok = runCatching {
                activity().startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrElse { false }
            if (ok) "已打开系统设置页（$page）" else err("无法打开设置页 $page")
        }
    )

    private fun setVolume() = AiTool(
        name = "system_set_volume",
        description = "调整音量。stream 可以是 music / ring / alarm / notification / call。",
        parameters = P.obj(
            mapOf(
                "stream" to P.str("音频通道", enum = listOf("music", "ring", "alarm", "notification", "call")),
                "percent" to P.int("目标音量百分比 0-100", min = 0, max = 100),
                "mute" to P.bool("是否静音该通道，默认 false", default = false)
            ),
            listOf("percent")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "把" + it.optString("stream", "music") + "音量调到 " + it.optInt("percent") + "%" },
        executor = { args ->
            val streamName = (Args.str(args, "stream") ?: "music").lowercase()
            val stream = when (streamName) {
                "ring" -> AudioManager.STREAM_RING
                "alarm" -> AudioManager.STREAM_ALARM
                "notification" -> AudioManager.STREAM_NOTIFICATION
                "call" -> AudioManager.STREAM_VOICE_CALL
                else -> AudioManager.STREAM_MUSIC
            }
            val am = activity().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(stream)
            val mute = Args.bool(args, "mute", false)
            val target = if (mute) 0 else (max * Args.int(args, "percent", 50).coerceIn(0, 100) / 100)
            val ok = runCatching {
                am.setStreamVolume(stream, target, 0)
                true
            }.getOrElse { false }
            if (ok) "已把 $streamName 音量设为 $target/$max" else err("调整音量失败")
        }
    )

    private fun setBrightness() = AiTool(
        name = "system_set_brightness",
        description = "调整屏幕亮度（0-100）。需要「修改系统设置」权限。",
        parameters = P.obj(
            mapOf("percent" to P.int("亮度百分比 0-100", min = 0, max = 100)),
            listOf("percent")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "把亮度调到 " + it.optInt("percent") + "%" },
        executor = { args ->
            val percent = Args.int(args, "percent", 50).coerceIn(5, 100)
            if (!Settings.System.canWrite(activity())) {
                runCatching {
                    activity().startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                            .setData(Uri.parse("package:" + activity().packageName))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return@AiTool err("缺少「修改系统设置」权限，已经帮用户打开授权页面。授权后再试一次。")
            }
            val value = (255 * percent / 100)
            val ok = runCatching {
                Settings.System.putInt(
                    activity().contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(
                    activity().contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    value
                )
                true
            }.getOrElse { false }
            if (ok) "屏幕亮度已设为 $percent%" else err("设置亮度失败")
        }
    )

    private fun flashlight() = AiTool(
        name = "system_flashlight",
        description = "打开或关闭手电筒（闪光灯）。",
        parameters = P.obj(
            mapOf("on" to P.bool("true 打开，false 关闭")),
            listOf("on")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "手电筒" + if (it.optBoolean("on", true)) "打开" else "关闭" },
        executor = { args ->
            val on = Args.bool(args, "on", true)
            val cm = activity().getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = torchId ?: runCatching {
                cm.cameraIdList.firstOrNull { cid ->
                    cm.getCameraCharacteristics(cid)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()
            if (id == null) return@AiTool err("这台设备没有可用的闪光灯")
            torchId = id
            val ok = runCatching {
                cm.setTorchMode(id, on)
                torchOn = on
                true
            }.getOrElse { false }
            if (ok) "手电筒已${if (on) "打开" else "关闭"}" else err("操作闪光灯失败")
        }
    )

    private fun speak() = AiTool(
        name = "system_tts_speak",
        description = "用系统语音朗读一段文字。",
        parameters = P.obj(
            mapOf("text" to P.str("要朗读的文字")),
            listOf("text")
        ),
        readOnly = false,
        summarize = { "朗读：" + it.optString("text").take(30) },
        executor = { args ->
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            ensureTts()
            if (!ttsReady) {
                pendingSpeech = text
                "语音引擎正在初始化，稍后会朗读。"
            } else {
                val ok = runCatching {
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ai-browser")
                    true
                }.getOrElse { false }
                if (ok) "正在朗读" else err("朗读失败，设备可能没有安装语音引擎")
            }
        }
    )

    private fun vibrate() = AiTool(
        name = "system_vibrate",
        description = "让手机震动一下。",
        parameters = P.obj(
            mapOf("ms" to P.int("震动时长毫秒，默认 400", default = 400, min = 50, max = 5000))
        ),
        readOnly = false,
        summarize = { "震动 " + it.optInt("ms", 400) + "ms" },
        executor = { args ->
            val ms = Args.int(args, "ms", 400).coerceIn(50, 5000).toLong()
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = activity().getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                activity().getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return@AiTool err("这台设备不支持震动")
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(ms)
                }
            }
            "已震动 ${ms}ms"
        }
    )

    private fun share() = AiTool(
        name = "system_share",
        description = "把一段文字通过系统分享面板分享到其它应用。",
        parameters = P.obj(
            mapOf(
                "text" to P.str("要分享的文字"),
                "title" to P.str("分享标题，可省略")
            ),
            listOf("text")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "分享：" + it.optString("text").take(30) },
        executor = { args ->
            val text = Args.str(args, "text") ?: return@AiTool err("缺少 text 参数")
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                Args.str(args, "title")?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = runCatching {
                activity().startActivity(Intent.createChooser(intent, "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrElse { false }
            if (ok) "已打开分享面板" else err("没有可以接收分享的应用")
        }
    )

    private fun openUrl() = AiTool(
        name = "system_open_url",
        description = "把网址交给系统里其它应用打开（例如 Chrome）。如果只是想在 ${Brand.NAME} 里打开，" +
                "应该用 browser_open_url。",
        parameters = P.obj(
            mapOf("url" to P.str("完整网址")),
            listOf("url")
        ),
        readOnly = false,
        requiresConfirmation = true,
        summarize = { "用其它应用打开 " + it.optString("url").take(60) },
        executor = { args ->
            val url = Args.str(args, "url") ?: return@AiTool err("缺少 url 参数")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = try {
                activity().startActivity(intent)
                true
            } catch (e: ActivityNotFoundException) {
                false
            }
            if (ok) "已交给其它应用打开" else err("没有应用能处理这个链接")
        }
    )

    // ------------------------------------------------------------------ 语音

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(activity()) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                runCatching { tts?.language = Locale.getDefault() }
                pendingSpeech?.let { text ->
                    pendingSpeech = null
                    runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ai-browser") }
                }
            }
        }
    }

    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false

        if (torchOn && torchId != null) {
            runCatching {
                val cm = activity().getSystemService(Context.CAMERA_SERVICE) as CameraManager
                cm.setTorchMode(torchId!!, false)
            }
            torchOn = false
        }
    }
}
