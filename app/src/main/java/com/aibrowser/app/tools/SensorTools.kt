package com.aibrowser.app.tools

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import com.aibrowser.app.ai.AiTool
import com.aibrowser.app.ai.Args
import com.aibrowser.app.ai.P
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 传感器 / 定位 / 蓝牙 / 电池。
 *
 * 这些是「不问也要知道」的信息，所以工具描述里明确告诉模型：能用就用，别每次都问用户要。
 */
class SensorTools(private val host: ToolHost) {

    private val ctx: Context get() = host.activity

    fun create(): List<AiTool> = listOf(
        locationTool(), sensorsTool(), bluetoothTool(), batteryTool()
    )

    // ------------------------------------------------------------------ 定位

    private fun locationTool() = AiTool(
        name = "device_location",
        description = "获取当前定位（经纬度、精度、速度、地址）。问天气、找附近、算距离、" +
                "或者任何跟「在哪」有关的问题时，直接调它，不要问用户要位置。",
        parameters = P.obj(emptyMap()),
        summarize = { "读取 GPS 定位" },
        executor = {
            val ok = host.ensurePermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (!ok) return@AiTool "用户没有授予定位权限，无法读取位置。"
            withContext(Dispatchers.IO) {
                runCatching { readLocation() }
                    .getOrElse { "定位失败：${it.message}" }
            }
        }
    )

    private suspend fun readLocation(): String {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return "手机的定位服务关着，请提示用户打开定位开关。"

        // 先拿上次已知位置
        var best: Location? = null
        for (p in providers) {
            val l = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || l.time > best!!.time) best = l
        }
        if (best == null || System.currentTimeMillis() - best!!.time > 60_000) {
            // 再要一次实时位置
            val fresh = withTimeoutOrNull(12_000) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val provider = providers.firstOrNull { it == LocationManager.GPS_PROVIDER }
                        ?: providers.first()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val cancel = CancellationSignal()
                        cont.invokeOnCancellation { cancel.cancel() }
                        lm.getCurrentLocation(provider, cancel, ctx.mainExecutor) { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        lm.requestSingleUpdate(provider, object : android.location.LocationListener {
                            override fun onLocationChanged(location: Location) {
                                if (cont.isActive) cont.resume(location)
                            }

                            override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) = Unit
                            override fun onProviderEnabled(p: String) = Unit
                            override fun onProviderDisabled(p: String) = Unit
                        }, ctx.mainLooper)
                    }
                }
            }
            if (fresh != null) best = fresh
        }
        val loc = best ?: return "暂时拿不到位置（室内或刚开定位，可以过一会儿再试）。"

        val sb = StringBuilder()
        sb.append("纬度：").append(String.format(Locale.US, "%.6f", loc.latitude)).append("\n")
        sb.append("经度：").append(String.format(Locale.US, "%.6f", loc.longitude)).append("\n")
        sb.append("精度：约 ").append(loc.accuracy.toInt()).append(" 米\n")
        if (loc.hasSpeed() && loc.speed > 0) {
            sb.append("速度：").append(String.format(Locale.US, "%.1f", loc.speed * 3.6f))
                .append(" 公里/小时\n")
        }
        if (loc.hasAltitude()) {
            sb.append("海拔：").append(loc.altitude.toInt()).append(" 米\n")
        }
        sb.append("来源：").append(if (loc.provider == LocationManager.GPS_PROVIDER) "GPS" else "网络")
        sb.append("（").append((System.currentTimeMillis() - loc.time) / 1000).append(" 秒前）\n")

        if (Geocoder.isPresent()) {
            val addr = runCatching {
                @Suppress("DEPRECATION")
                Geocoder(ctx, Locale.CHINA).getFromLocation(loc.latitude, loc.longitude, 1)
                    ?.firstOrNull()?.getAddressLine(0)
            }.getOrNull()
            if (!addr.isNullOrBlank()) sb.append("大致地址：").append(addr).append("\n")
        }
        sb.append("地图链接：https://uri.amap.com/marker?position=")
            .append(loc.longitude).append(",").append(loc.latitude)
        return sb.toString()
    }

    // ------------------------------------------------------------------ 传感器

    private fun sensorsTool() = AiTool(
        name = "device_sensors",
        description = "读取手机传感器：加速度、陀螺仪、光线、距离、磁场、气压、温湿度、计步、心率。" +
                "判断「手机是不是在动」「是不是暗」「拿在手里还是放桌上」这类问题，直接读，不要靠猜。",
        parameters = P.obj(
            mapOf("type" to P.str(
                "要读哪一类：all / motion / environment / health",
                listOf("all", "motion", "environment", "health")
            ))
        ),
        summarize = { "读取传感器" },
        executor = { args ->
            val type = Args.str(args, "type") ?: "all"
            withContext(Dispatchers.IO) {
                runCatching { readSensors(type) }.getOrElse { "读取传感器失败：${it.message}" }
            }
        }
    )

    private suspend fun readSensors(kind: String): String {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val all = sm.getSensorList(Sensor.TYPE_ALL)
        if (all.isEmpty()) return "这台设备没有可用传感器。"

        val motion = listOf(
            Sensor.TYPE_ACCELEROMETER to "加速度",
            Sensor.TYPE_GYROSCOPE to "陀螺仪",
            Sensor.TYPE_LINEAR_ACCELERATION to "线性加速度",
            Sensor.TYPE_ROTATION_VECTOR to "旋转向量",
            Sensor.TYPE_STEP_COUNTER to "累计步数",
            Sensor.TYPE_SIGNIFICANT_MOTION to "显著运动"
        )
        val env = listOf(
            Sensor.TYPE_LIGHT to "光线",
            Sensor.TYPE_PROXIMITY to "距离",
            Sensor.TYPE_PRESSURE to "气压",
            Sensor.TYPE_AMBIENT_TEMPERATURE to "环境温度",
            Sensor.TYPE_RELATIVE_HUMIDITY to "相对湿度",
            Sensor.TYPE_MAGNETIC_FIELD to "磁场"
        )
        val health = listOf(
            Sensor.TYPE_HEART_RATE to "心率",
            Sensor.TYPE_STEP_DETECTOR to "计步"
        )

        val wanted = when (kind) {
            "motion" -> motion
            "environment" -> env
            "health" -> health
            else -> motion + env + health
        }

        val sb = StringBuilder()
        sb.append("设备：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
        sb.append("共 ").append(all.size).append(" 个传感器\n\n")

        var got = 0
        for ((type, label) in wanted) {
            val sensor = all.firstOrNull { it.type == type } ?: continue
            val v = sample(sm, sensor)
            sb.append("· ").append(label)
            if (v == null) {
                sb.append("：读取超时\n")
            } else {
                sb.append("：").append(formatSensor(type, v)).append("\n")
                got++
            }
        }
        if (got == 0) sb.append("\n（都没读到值，可能是设备不支持或权限不足）\n")

        if (kind == "all" || kind == "health") {
            val ok = host.ensurePermissions(Manifest.permission.BODY_SENSORS)
            if (!ok) sb.append("\n提示：没有心率权限，健康类传感器读不到。")
        }
        return sb.toString()
    }

    private suspend fun sample(sm: SensorManager, sensor: Sensor): FloatArray? =
        withTimeoutOrNull(1500) {
            suspendCancellableCoroutine<FloatArray?> { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        sm.unregisterListener(this)
                        if (cont.isActive) cont.resume(event.values.copyOf())
                    }

                    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
                }
                cont.invokeOnCancellation { runCatching { sm.unregisterListener(listener) } }
                val ok = sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                if (!ok && cont.isActive) cont.resume(null)
            }
        }

    private fun formatSensor(type: Int, v: FloatArray): String = when (type) {
        Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LINEAR_ACCELERATION ->
            String.format(Locale.US, "x=%.2f y=%.2f z=%.2f m/s²（合加速度 %.2f）", v[0], v[1], v[2], mag(v))
        Sensor.TYPE_GYROSCOPE ->
            String.format(Locale.US, "x=%.3f y=%.3f z=%.3f rad/s", v[0], v[1], v[2])
        Sensor.TYPE_MAGNETIC_FIELD ->
            String.format(Locale.US, "x=%.1f y=%.1f z=%.1f μT（强度 %.1f）", v[0], v[1], v[2], mag(v))
        Sensor.TYPE_LIGHT -> String.format(Locale.US, "%.0f lux", v[0])
        Sensor.TYPE_PROXIMITY -> String.format(Locale.US, "%.1f cm", v[0])
        Sensor.TYPE_PRESSURE -> String.format(Locale.US, "%.1f hPa", v[0])
        Sensor.TYPE_AMBIENT_TEMPERATURE -> String.format(Locale.US, "%.1f °C", v[0])
        Sensor.TYPE_RELATIVE_HUMIDITY -> String.format(Locale.US, "%.0f %%", v[0])
        Sensor.TYPE_STEP_COUNTER -> String.format(Locale.US, "%.0f 步", v[0])
        Sensor.TYPE_HEART_RATE -> String.format(Locale.US, "%.0f bpm", v[0])
        else -> v.joinToString(", ") { String.format(Locale.US, "%.2f", it) }
    }

    private fun mag(v: FloatArray): Double = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() })

    // ------------------------------------------------------------------ 蓝牙

    private fun bluetoothTool() = AiTool(
        name = "device_bluetooth",
        description = "查看蓝牙开关状态、已配对设备、本机蓝牙名称。判断「蓝牙连没连」「有没有连耳机/车机」时用它。",
        parameters = P.obj(emptyMap()),
        summarize = { "查看蓝牙状态" },
        executor = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val ok = host.ensurePermissions(Manifest.permission.BLUETOOTH_CONNECT)
                if (!ok) return@AiTool "用户没有授予蓝牙权限，读不到配对设备。"
            }
            withContext(Dispatchers.IO) {
                runCatching {
                    val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
                    val adapter: BluetoothAdapter? = bm.adapter
                    if (adapter == null) return@runCatching "这台设备没有蓝牙。"
                    val sb = StringBuilder()
                    sb.append("蓝牙：").append(if (adapter.isEnabled) "已开启" else "已关闭").append("\n")
                    if (adapter.isEnabled) {
                        runCatching {
                            sb.append("本机名称：").append(adapter.name ?: "未知").append("\n")
                        }
                        val bonded = runCatching { adapter.bondedDevices }.getOrNull()
                        if (bonded.isNullOrEmpty()) {
                            sb.append("已配对设备：没有\n")
                        } else {
                            sb.append("已配对设备（").append(bonded.size).append(" 个）：\n")
                            bonded.forEach { d ->
                                val name = runCatching { d.name }.getOrNull() ?: "未命名"
                                sb.append("· ").append(name).append("　").append(d.address)
                                sb.append("　").append(bondState(d.bondState)).append("\n")
                            }
                        }
                    } else {
                        sb.append("（蓝牙关着，看不到配对设备）")
                    }
                    sb.toString()
                }.getOrElse { "读取蓝牙失败：${it.message}" }
            }
        }
    )

    private fun bondState(s: Int): String = when (s) {
        android.bluetooth.BluetoothDevice.BOND_BONDED -> "已配对"
        android.bluetooth.BluetoothDevice.BOND_BONDING -> "配对中"
        else -> "未配对"
    }

    // ------------------------------------------------------------------ 电池

    private fun batteryTool() = AiTool(
        name = "device_battery",
        description = "读取电量、是否在充电、温度、电压。用户问「还能撑多久」「电量多少」时直接用。",
        parameters = P.obj(emptyMap()),
        summarize = { "读取电量" },
        executor = {
            withContext(Dispatchers.IO) {
                runCatching {
                    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                        ?: return@runCatching "读不到电池信息。"
                    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val pct = if (scale > 0) level * 100 / scale else level
                    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                    val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
                    val volt = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000.0
                    "电量：$pct%\n状态：${if (charging) "充电中" else "未充电"}\n" +
                            "温度：${String.format(Locale.US, "%.1f", temp)} °C\n" +
                            "电压：${String.format(Locale.US, "%.2f", volt)} V"
                }.getOrElse { "读取电池失败：${it.message}" }
            }
        }
    )
}
