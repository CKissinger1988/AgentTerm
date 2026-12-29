package dev.clydevibe.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.view.InputDevice
import java.io.File
import java.util.Locale

/** Read-only diagnostics for the Android device that hosts PRoot and the IDE. */
internal object AndroidHostDiagnostics {
    fun linuxArch(supportedAbis: List<String>): String? = when {
        "arm64-v8a" in supportedAbis -> "aarch64"
        "x86_64" in supportedAbis -> "x86_64"
        else -> null
    }

    fun compatibilitySummary(supportedAbis: List<String>, apiLevel: Int): String {
        val arch = linuxArch(supportedAbis)
            ?: return "Unsupported CPU ABI — ClydeVibe requires ARM64 or x86_64."
        return arch + " Linux runtime · Android API " + apiLevel
    }

    fun collect(activity: Activity, rootfs: File): String {
        val context = activity.applicationContext
        val abis = Build.SUPPORTED_ABIS.toList()
        val arch = linuxArch(abis)
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
        val runtime = Runtime.getRuntime()
        val display = if (Build.VERSION.SDK_INT >= 30) activity.display ?: activity.windowManager.defaultDisplay
            else activity.windowManager.defaultDisplay
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getMetrics(metrics)
        val config = activity.resources.configuration
        val inputDevices: List<InputDevice> = InputDevice.getDeviceIds()
            .map { deviceId -> InputDevice.getDevice(deviceId) }
            .filterNotNull()
        val keyboards = inputDevices.filter { device ->
            (device.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD
        }
        val mice = inputDevices.filter { device ->
            (device.sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
        }
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val displays = displayManager?.displays.orEmpty()
        val externalDisplays = displays.filter { it.displayId != display.displayId }
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPercent = runCatching {
            battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        }.getOrDefault(-1)
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            power?.currentThermalStatus?.let(::thermalLabel) ?: "Unavailable"
        } else "Not exposed by this Android version"
        val storage = runCatching {
            val stat = StatFs(rootfs.absolutePath)
            formatBytes(stat.availableBytes) + " free / " + formatBytes(stat.totalBytes) + " total"
        }.getOrDefault("Unavailable")
        val orientation = when (config.orientation) {
            android.content.res.Configuration.ORIENTATION_LANDSCAPE -> "landscape"
            android.content.res.Configuration.ORIENTATION_PORTRAIT -> "portrait"
            else -> "undefined"
        }
        val keyboard = when (config.keyboard) {
            android.content.res.Configuration.KEYBOARD_QWERTY -> "hardware keyboard configured"
            android.content.res.Configuration.KEYBOARD_12KEY -> "12-key keyboard configured"
            else -> "no hardware keyboard configured"
        }
        val displaySummary = buildString {
            append(display.name + " (ID " + display.displayId + ")")
            if (externalDisplays.isNotEmpty()) {
                append("\nExternal displays: ")
                append(externalDisplays.joinToString { it.name + " (ID " + it.displayId + ")" })
            } else append("\nExternal displays: none detected")
        }
        return buildString {
            appendLine("ANDROID HOST")
            appendLine("Device: " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ")")
            appendLine("Android: " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT)
            appendLine("Linux ABI: " + (arch ?: "UNSUPPORTED") + " · supported ABIs: " + abis.joinToString())
            appendLine("CPU cores: " + runtime.availableProcessors() + " · RAM: " + formatBytes(memory.totalMem) + " total / " + formatBytes(memory.availMem) + " available")
            appendLine("App data storage: " + storage)
            appendLine("Window: " + config.screenWidthDp + " × " + config.screenHeightDp + " dp · " + orientation + " · " + metrics.widthPixels + " × " + metrics.heightPixels + " px @ " + String.format(Locale.US, "%.1f", display.refreshRate) + " Hz")
            appendLine("Input: " + keyboard + " · keyboards: " + keyboards.size + " · mice: " + mice.size + " · touch: " + activity.packageManager.hasSystemFeature("android.hardware.touchscreen"))
            appendLine(displaySummary)
            appendLine("Battery: " + (if (batteryPercent in 0..100) batteryPercent.toString() + "%" else "Unavailable") + " · thermal state: " + thermal)
            appendLine()
            if (arch == null) {
                appendLine("BLOCKER: This device ABI is not supported by the bundled Linux runtime.")
            } else {
                appendLine("Linux runtime: supported (" + arch + "). Heavy builds and local LLMs may be limited by available RAM, free storage, and thermal throttling.")
            }
            append("Note: display and input detection reflects the current Android window and devices visible to Android; verify DeX behavior on the actual Galaxy hardware.")
        }
    }

    private fun thermalLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "none"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
        else -> "unknown (" + status + ")"
    }

    private fun formatBytes(value: Long): String {
        if (value <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var size = value.toDouble()
        var index = 0
        while (size >= 1024.0 && index < units.lastIndex) {
            size /= 1024.0
            index++
        }
        return String.format(Locale.US, "%.1f %s", size, units[index])
    }
}
