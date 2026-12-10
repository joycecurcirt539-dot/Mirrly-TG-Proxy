/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.mirrly.tgproxy.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

private const val DEFAULT_MAX_APP_ICON_SIZE_PX = 96

data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)

fun renderBoundedAppIcon(
    drawable: Drawable,
    maxSizePx: Int = DEFAULT_MAX_APP_ICON_SIZE_PX
): ImageBitmap? {
    return try {
        val rawW = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else maxSizePx
        val rawH = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else maxSizePx
        val scale = minOf(1f, maxSizePx.toFloat() / maxOf(rawW, rawH))
        val targetW = (rawW * scale).toInt().coerceAtLeast(1)
        val targetH = (rawH * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, targetW, targetH)
        drawable.draw(canvas)
        bitmap.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

@Suppress("DEPRECATION")
fun queryInstalledApplicationInfo(pm: PackageManager, pkg: String): ApplicationInfo? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            pm.getApplicationInfo(pkg, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: Throwable) {
        null
    }
}

/**
 * Loads launcher applications plus any extra packages declared in `<queries>`,
 * sorted case-insensitively by display label. Call off the main thread.
 */
fun loadInstalledAppEntries(
    context: Context,
    extraPackages: Iterable<String> = emptyList()
): List<InstalledAppEntry> {
    val pm = context.packageManager
    val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(mainIntent, 0)
    }
    val ownPkg = context.packageName
    val appInfoByPackage = LinkedHashMap<String, ApplicationInfo>()

    for (resolveInfo in resolveInfos) {
        val appInfo = resolveInfo.activityInfo?.applicationInfo ?: continue
        if (appInfo.packageName != ownPkg && !appInfoByPackage.containsKey(appInfo.packageName)) {
            appInfoByPackage[appInfo.packageName] = appInfo
        }
    }

    for (pkg in extraPackages) {
        if (pkg.isBlank() || pkg == ownPkg || appInfoByPackage.containsKey(pkg)) continue
        queryInstalledApplicationInfo(pm, pkg)?.let { extraInfo ->
            appInfoByPackage[pkg] = extraInfo
        }
    }

    return appInfoByPackage.values
        .map { appInfo ->
            val rawLabel = try {
                appInfo.loadLabel(pm).toString().trim()
            } catch (_: Throwable) {
                ""
            }
            InstalledAppEntry(
                packageName = appInfo.packageName,
                label = rawLabel.ifEmpty { appInfo.packageName },
                icon = try {
                    appInfo.loadIcon(pm)
                } catch (_: Throwable) {
                    null
                }
            )
        }
        .sortedBy { it.label.lowercase() }
}
