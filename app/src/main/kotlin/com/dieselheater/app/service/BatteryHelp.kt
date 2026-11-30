package com.dieselheater.app.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Phone-maker-specific steps that keep the app running in the background (design: "Battery optimisation").
 * [maker] names the skin the steps are for; [intentHint] is a best-effort "package/class" of that maker's
 * own settings screen, which may be missing or renamed on a given model: the UI must try it inside
 * try/catch (ActivityNotFoundException, SecurityException) and fall back to the app's details page.
 */
data class MakerSteps(val maker: String, val steps: List<String>, val intentHint: String?)

private const val APP = "Bluetooth Diesel Heater Control"

/** Steps for `Build.MANUFACTURER` [manufacturer], or null when the battery exemption alone is enough (Pixel and others). */
fun makerSteps(manufacturer: String): MakerSteps? = when (manufacturer.trim().lowercase()) {
    "oppo", "oneplus", "realme" -> MakerSteps(
        "OPPO / OnePlus / realme (ColorOS)",
        listOf(
            "Open Settings > Apps > App management > $APP > Battery usage and turn on \"Allow background activity\".",
            "Turn on \"Allow auto-launch\" for $APP (Settings > Apps > Auto-launch).",
            "Open Recents, tap the menu on the $APP card and choose Lock, so clearing apps doesn't close it.",
        ),
        "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
    )
    "samsung" -> MakerSteps(
        "Samsung (One UI)",
        listOf(
            "Open Settings > Battery > Background usage limits.",
            "Turn off \"Put unused apps to sleep\" (or make sure $APP is not in the sleeping lists).",
            "Open \"Never auto sleeping apps\" and add $APP.",
        ),
        "com.samsung.android.lool/com.samsung.android.sm.battery.ui.usage.CheckableAppListActivity",
    )
    "vivo", "iqoo" -> MakerSteps(
        "vivo (Funtouch / OriginOS)",
        listOf(
            "Open Settings > Battery > Background power consumption management.",
            "Find $APP and choose \"Allow high background power use\".",
        ),
        "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
    )
    "xiaomi", "redmi", "poco" -> MakerSteps(
        "Xiaomi / Redmi / POCO (HyperOS / MIUI)",
        listOf(
            "Open Settings > Apps > Manage apps > $APP > Battery saver and choose \"No restrictions\".",
            "Turn on Autostart for $APP (Settings > Apps > Permissions > Autostart).",
        ),
        "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
    )
    "honor", "huawei" -> MakerSteps(
        "Honor / Huawei (MagicOS / EMUI)",
        listOf(
            "Open Settings > Battery > App launch.",
            "Turn off automatic management for $APP and switch on Auto-launch, Secondary launch and Run in background manually.",
        ),
        "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    )
    else -> null
}

/** Android's own battery-optimisation exemption (the part every phone needs). */
object BatteryExemption {
    fun isExempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** The system dialog that asks to exempt this app (fine for a sideloaded app). */
    fun requestIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The list of all apps' battery-optimisation state, for when the direct request is refused. */
    fun listIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** This app's details page: the fallback for a maker screen [MakerSteps.intentHint] that doesn't exist. */
    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
