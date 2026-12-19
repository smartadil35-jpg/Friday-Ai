package com.friday.videostudio

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/** Conservative preflight for on-device video exports. */
object FridayPhoneSafety {
    data class Result(val allowed: Boolean, val message: String = "", val warning: String = "")

    fun check(context: Context): Result {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val plugged = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
            power.currentThermalStatus
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE) else PowerManager.THERMAL_STATUS_NONE

        if (thermal >= PowerManager.THERMAL_STATUS_MODERATE) {
            return Result(false, "Phone abhi garam hai. FRIDAY ne export rok diya hai. Phone thanda hone ke baad dobara try karo.")
        }
        if (percent in 0..14 && !plugged) {
            return Result(false, "Battery ${percent}% hai. Video export ke liye kam se kam 15% charge karo.")
        }
        val warning = when {
            percent in 15..24 && !plugged -> "Battery ${percent}% hai; export se battery jaldi khatam ho sakti hai."
            thermal == PowerManager.THERMAL_STATUS_LIGHT -> "Phone halka warm hai. Export shuru karne se pehle dhyan rahe; zyada garam hone par Android khud performance limit kar sakta hai."
            else -> ""
        }
        return Result(true, warning = warning)
    }
}
