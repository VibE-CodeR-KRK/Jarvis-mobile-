package com.example.runtime

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import com.example.domain.model.HardwareProfile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

data class ThermalStatusSnapshot(
    val batteryTempC: Float,
    val osThermalStatus: Int,
    val label: String,
    val shouldThrottleInference: Boolean,
)

interface SystemTelemetryReader {
    fun readCurrentAvailableRamMb(): Int
    fun readFreeStorageBytes(): Long
    fun readThermalStatus(): ThermalStatusSnapshot
}

class HardwareTelemetryProvider(private val context: Context) : SystemTelemetryReader {

    fun observeHardwareProfile(intervalMs: Long = 3_000L): Flow<HardwareProfile> = flow {
        while (currentCoroutineContext().isActive) {
            emit(readHardwareProfile())
            delay(intervalMs)
        }
    }

    override fun readCurrentAvailableRamMb(): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val memInfo = ActivityManager.MemoryInfo()
        return runCatching {
            am.getMemoryInfo(memInfo)
            (memInfo.availMem / (1024L * 1024L)).toInt()
        }.getOrDefault(0)
    }

    override fun readFreeStorageBytes(): Long {
        return runCatching {
            StatFs(context.filesDir.path).availableBytes
        }.getOrDefault(0L)
    }

    override fun readThermalStatus(): ThermalStatusSnapshot {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val batteryTempC = if (tempTenths > 0) tempTenths / 10f else 0f

        val osStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }

        val label = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && osStatus >= PowerManager.THERMAL_STATUS_CRITICAL ->
                "Critical Thermal Throttling"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && osStatus >= PowerManager.THERMAL_STATUS_SEVERE ->
                "Severe — Throttle Decode"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && osStatus >= PowerManager.THERMAL_STATUS_MODERATE ->
                "Moderate Warmth"
            batteryTempC >= 40.0f -> "Warm (${batteryTempC}°C)"
            batteryTempC > 0f -> "Nominal"
            else -> "Unavailable"
        }

        val throttle = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && osStatus >= PowerManager.THERMAL_STATUS_SEVERE) ||
            batteryTempC >= 43.0f

        return ThermalStatusSnapshot(
            batteryTempC = batteryTempC,
            osThermalStatus = osStatus,
            label = label,
            shouldThrottleInference = throttle,
        )
    }

    fun readHardwareProfile(): HardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val hasLiveMem = runCatching {
            am?.getMemoryInfo(memInfo)
            memInfo.totalMem > 0L
        }.getOrDefault(false)

        val physicalRamGb = if (hasLiveMem) {
            ((memInfo.totalMem / (1024f * 1024f * 1024f)) * 10f).roundToInt() / 10f
        } else {
            0f
        }
        val availableRamGb = if (hasLiveMem) {
            ((memInfo.availMem / (1024f * 1024f * 1024f)) * 100f).roundToInt() / 100f
        } else {
            0f
        }
        val lowMemThresholdMb = if (hasLiveMem) (memInfo.threshold / (1024L * 1024L)).toInt() else 0

        val statFs = runCatching { StatFs(context.filesDir.path) }.getOrNull()
        val totalStorageGb = if (statFs != null) {
            ((statFs.totalBytes / (1024f * 1024f * 1024f)) * 10f).roundToInt() / 10f
        } else {
            0f
        }
        val freeStorageGb = if (statFs != null) {
            ((statFs.availableBytes / (1024f * 1024f * 1024f)) * 10f).roundToInt() / 10f
        } else {
            0f
        }

        val thermal = readThermalStatus()
        val deviceLabel = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
            .joinToString(" ")
            .trim()
            .ifBlank { "Android Device" }

        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val androidRel = Build.VERSION.RELEASE ?: "unknown"
        val hardwareBoard = Build.HARDWARE ?: "unknown"

        return HardwareProfile(
            deviceName = deviceLabel,
            soc = "${Build.BOARD} / $hardwareBoard (Target: Snapdragon 865)",
            gpu = "OpenCL/GPU unverified (CPU baseline active)",
            dsp = "Hexagon / NPU unused in v1",
            physicalRamGb = physicalRamGb,
            availableRamGb = availableRamGb,
            lowMemoryThresholdMb = lowMemThresholdMb,
            isLowMemory = hasLiveMem && memInfo.lowMemory,
            totalStorageGb = totalStorageGb,
            freeStorageGb = freeStorageGb,
            androidVersion = "Android $androidRel (SDK ${Build.VERSION.SDK_INT})",
            abi = abi,
            processCpuElapsedMs = Process.getElapsedCpuTime(),
            batteryTempC = thermal.batteryTempC,
            thermalStatusCode = thermal.osThermalStatus,
            thermalState = thermal.label,
            telemetrySourceLabel = if (hasLiveMem) "Live Android ActivityManager + PowerManager + StatFs" else "Probe Unavailable",
            isLiveAndroidProbe = hasLiveMem,
        )
    }
}
