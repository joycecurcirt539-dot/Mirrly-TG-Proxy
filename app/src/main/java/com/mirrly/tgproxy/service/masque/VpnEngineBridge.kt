/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.service.masque

/**
 * Central engine selector separating the primary MASQUE WARP implementation
 * from the legacy AWG VPN engine (`MirrlyVpnService` / `libmirrlyvpn.so`).
 *
 * Switching [USE_MASQUE_PRIMARY] or removing either package does not break
 * the other engine's native library, preferences, or service code.
 */
object VpnEngineBridge {
    const val USE_MASQUE_PRIMARY: Boolean = true
}
