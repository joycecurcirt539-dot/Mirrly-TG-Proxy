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

package com.mirrly.tgproxy.service.vpn

/**
 * Curated package matchers for one-tap Split Tunneling presets.
 *
 * Uses dot-delimited reverse-DNS segment matching for `.ru` packages paired with
 * explicit prefixes and package IDs for Russian services whose package names use
 * generic TLDs (for example `com.idamob.tinkoff.android` or `com.yandex.*`).
 */
object SplitTunnelPresets {

    private val RU_SEGMENT_REGEX = Regex("(^|\\.)ru(\\.|$)")

    private val RUSSIAN_EXACT_PACKAGES = setOf(
        // Banks & Fintech
        "com.idamob.tinkoff.android",
        "com.openbank",
        "com.qiwi.wallet",
        "com.yoomoney.app",
        "com.yamoney.app",
        "com.bspb.android",
        "com.bankuralsib",
        "com.uralsib.bank",
        "com.pochtabank.dbo",
        "com.idamob.pochtabank.android",
        // Ecosystems, Social, Messengers, Marketplaces, Delivery, Media, State
        "com.vkontakte.android",
        "com.my.mail",
        "com.mail.ru",
        "com.odnoklassniki.android",
        "com.avito.android",
        "com.ozon.app.android",
        "com.lamoda.lite",
        "com.octopod.russianpost.client.android",
        "com.tutu.tutu_android",
        "com.samokat.app",
        "com.deliveryclub",
        "com.flowwow",
        "com.ivi.client",
        "com.tnt.premier",
        "com.kinopoisk",
        "com.kms.free",
        "com.drweb",
        "com.rt.wink",
        "com.whoosh.app",
        "com.urentbike.app",
        "com.delimobil",
        "com.sunlight.app",
        "com.eldorado",
        "com.dns.shop",
        "com.drive2",
        "com.oneme.app",
        "com.mos.app",
        "com.s7.android",
        "com.icemobile.lenta.prod",
        "tv.okko.android",
        "org.stepik.droid"
    )

    private val RUSSIAN_PACKAGE_PREFIXES = listOf(
        "com.tinkoff.",
        "com.tbank.",
        "com.tcsbank.",
        "com.sberbank.",
        "com.sberdevices.",
        "com.yandex.",
        "com.vk.",
        "com.vkontakte.",
        "com.alfabank.",
        "com.vtb.",
        "com.gazprombank.",
        "com.sovcombank.",
        "com.dublgis.",
        "com.ozon.",
        "com.wildberries.",
        "com.avito.",
        "com.cdek.",
        "com.edostavka.",
        "com.russianpost.",
        "com.rzd.",
        "com.pyaterochka.",
        "com.perekrestok.",
        "com.vkusvill.",
        "com.samokat.",
        "com.magnit.",
        "com.rutube.",
        "com.kaspersky.",
        "com.drweb.",
        "com.gosuslugi.",
        "com.yoomoney.",
        "com.yamoney.",
        "com.mailru.",
        "com.okko.",
        "tv.okko.",
        "com.kion.",
        "com.mts.",
        "com.megafon.",
        "com.beeline.",
        "com.yota.",
        "com.rostel.",
        "com.citilink.",
        "com.mvideo.",
        "com.sportmaster.",
        "com.aeroflot."
    )

    /**
     * Curated OEM analytics, background telemetry, and preinstalled service packages.
     * Kept strictly synchronized with `<queries>` entries in `AndroidManifest.xml`.
     */
    val TELEMETRY_PACKAGES: Set<String> = linkedSetOf(
        "com.miui.analytics",
        "com.miui.daemon",
        "com.xiaomi.joyose",
        "com.huawei.bd",
        "com.hihonor.bd",
        "com.samsung.android.daagent",
        "com.samsung.android.rubin.app",
        "com.heytap.mcs",
        "com.oplus.crashbox",
        "com.facebook.system",
        "com.facebook.appmanager",
        "com.facebook.services"
    )

    fun isRussianServicePackage(packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        if (normalized.isEmpty()) return false
        if (RU_SEGMENT_REGEX.containsMatchIn(normalized)) return true
        if (normalized in RUSSIAN_EXACT_PACKAGES) return true
        return RUSSIAN_PACKAGE_PREFIXES.any { prefix -> normalized.startsWith(prefix) }
    }

    fun isTelemetryPackage(packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        return normalized.isNotEmpty() && normalized in TELEMETRY_PACKAGES
    }

    fun findRussianServicePackages(installedPackages: Iterable<String>): Set<String> {
        return installedPackages.filterTo(LinkedHashSet()) { isRussianServicePackage(it) }
    }

    fun findTelemetryPackages(installedPackages: Iterable<String>): Set<String> {
        return installedPackages.filterTo(LinkedHashSet()) { isTelemetryPackage(it) }
    }
}
