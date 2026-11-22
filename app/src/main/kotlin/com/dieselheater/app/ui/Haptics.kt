package com.dieselheater.app.ui

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager

object Haptics {
    /** The strong buzz of an emergency stop (needs the VIBRATE permission, which the manifest declares). */
    fun strongBuzz(context: Context) {
        try {
            val v = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
            if (v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE.coerceAtLeast(255)))
        } catch (e: Exception) {
            // no vibrator, or not allowed: the stop itself must never depend on it
        }
    }
}
