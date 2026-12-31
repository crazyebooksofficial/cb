package com.crazyebooks.admin

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * 1.8.1: the three things a Chinese OEM phone needs before an alert can arrive with the app
 * closed - notification permission, battery exemption, and auto-start. One place, one tap each,
 * and every page opened is the OEM's own page rather than a settings maze.
 */
object Health {

    fun oem(): String = (Build.MANUFACTURER ?: "").lowercase().trim()

    fun isOemDevice(): Boolean = listOf(
        "xiaomi", "redmi", "poco", "oppo", "realme", "vivo", "iqoo",
        "huawei", "honor", "oneplus", "meizu", "asus", "lenovo", "tecno", "infinix", "itel"
    ).any { oem().contains(it) }

    fun oemLabel(): String = when {
        oem().contains("xiaomi") || oem().contains("redmi") || oem().contains("poco") -> "MIUI / HyperOS"
        oem().contains("realme") -> "realme UI"
        oem().contains("oppo") -> "ColorOS"
        oem().contains("vivo") || oem().contains("iqoo") -> "Funtouch / OriginOS"
        oem().contains("huawei") || oem().contains("honor") -> "EMUI / MagicOS"
        oem().contains("oneplus") -> "OxygenOS"
        else -> (Build.MANUFACTURER ?: "this phone")
    }

    /** Opens the OEM auto-start page for this phone. Returns false when nothing opened. */
    fun openAutoStart(ctx: Context): Boolean {
        val tries = mutableListOf<Intent>()
        when {
            oem().contains("xiaomi") || oem().contains("redmi") || oem().contains("poco") -> {
                tries += Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
                tries += Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"))
            }
            oem().contains("oppo") || oem().contains("realme") -> {
                tries += Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"))
                tries += Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"))
                tries += Intent().setComponent(ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"))
                tries += Intent().setComponent(ComponentName("com.realme.securitymanager", "com.realme.securitymanager.permission.startup.StartupAppListActivity"))
            }
            oem().contains("vivo") || oem().contains("iqoo") -> {
                tries += Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
                tries += Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"))
            }
            oem().contains("huawei") || oem().contains("honor") -> {
                tries += Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
                tries += Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"))
            }
            oem().contains("oneplus") -> {
                tries += Intent().setComponent(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"))
            }
            oem().contains("asus") -> {
                tries += Intent().setComponent(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"))
            }
        }
        tries += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
        for (i in tries) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: Exception) {
            }
        }
        return false
    }
}
