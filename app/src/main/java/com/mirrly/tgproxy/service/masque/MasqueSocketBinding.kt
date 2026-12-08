/*
 * Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
 * Copyright (c) 2026 GeorgeXie2333
 * Adapted for Mirrly TG Proxy.
 */

package com.mirrly.tgproxy.service.masque

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.net.Inet4Address
import java.net.Inet6Address
import android.net.LinkAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val ANDROID_ENONET = 64

internal class MasquePhysicalNetworkMonitor(
    private val connectivityManager: ConnectivityManager,
    private val onPhysicalNetworkChanged: (generation: Long) -> Unit
) {
    private val generation = AtomicLong(0L)
    private val registered = AtomicBoolean(false)

    @Volatile
    private var currentNetwork: Network? = null

    @Volatile
    private var currentFamilyMask: Int = 0

    private val networksByHandle = HashMap<Long, Network>()
    private val networkHistory = HashMap<Long, Network>()
    private val lock = Any()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateActiveNetwork(network)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
            updateActiveNetwork(network)
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            synchronized(lock) {
                if (currentNetwork == network) {
                    currentFamilyMask = computeFamilyMask(linkProperties)
                }
            }
        }

        override fun onLost(network: Network) {
            val nextGen: Long?
            synchronized(lock) {
                networksByHandle.remove(network.networkHandle)
                if (currentNetwork == network) {
                    currentNetwork = networksByHandle.values.firstOrNull()
                    currentFamilyMask = currentNetwork?.let { n ->
                        computeFamilyMask(connectivityManager.getLinkProperties(n))
                    } ?: 0
                    nextGen = generation.incrementAndGet()
                } else {
                    nextGen = null
                }
            }
            if (nextGen != null) {
                onPhysicalNetworkChanged(nextGen)
            }
        }
    }

    fun start() {
        if (!registered.compareAndSet(false, true)) return
        seedFromActiveNonVpnNetwork()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            connectivityManager.registerNetworkCallback(request, callback)
        } catch (_: Throwable) {
            registered.set(false)
        }
    }

    fun stop() {
        if (!registered.compareAndSet(true, false)) return
        try {
            connectivityManager.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
        }
        synchronized(lock) {
            currentNetwork = null
            currentFamilyMask = 0
            networksByHandle.clear()
        }
    }

    fun currentGeneration(): Long = generation.get()

    fun currentUnderlyingNetwork(): Network? = currentNetwork

    fun networkForGeneration(expectedGeneration: Long): Network? =
        synchronized(lock) {
            if (generation.get() == expectedGeneration) {
                currentNetwork
            } else {
                networkHistory[expectedGeneration] ?: currentNetwork
            }
        }

    fun familyMask(): Int {
        val current = currentFamilyMask
        if ((current and MasqueNativeEngine.FAMILY_MASK_AUTHORITATIVE) != 0) {
            return current
        }
        val net = currentNetwork ?: return 0
        val computed = computeFamilyMask(connectivityManager.getLinkProperties(net))
        if (computed != 0) {
            currentFamilyMask = computed
        }
        return computed
    }

    fun resolveHost(host: String): Array<String> {
        val network = currentNetwork
        return try {
            val addrs = if (network != null) {
                network.getAllByName(host)
            } else {
                java.net.InetAddress.getAllByName(host)
            }
            addrs.mapNotNull { it.hostAddress }.distinct().toTypedArray()
        } catch (_: Throwable) {
            emptyArray()
        }
    }

    @Suppress("DEPRECATION")
    private fun seedFromActiveNonVpnNetwork() {
        try {
            val active = connectivityManager.activeNetwork
            if (active != null) {
                val caps = connectivityManager.getNetworkCapabilities(active)
                if (caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                ) {
                    updateActiveNetwork(active)
                    return
                }
            }
            for (net in connectivityManager.allNetworks) {
                val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
                updateActiveNetwork(net)
                break
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateActiveNetwork(network: Network) {
        val lp = try {
            connectivityManager.getLinkProperties(network)
        } catch (_: Throwable) {
            null
        }
        val mask = computeFamilyMask(lp)
        var changedGen: Long? = null
        synchronized(lock) {
            networksByHandle[network.networkHandle] = network
            if (currentNetwork != network) {
                currentNetwork = network
                currentFamilyMask = mask
                val gen = generation.incrementAndGet()
                networkHistory[gen] = network
                networkHistory[0L] = network
                if (networkHistory.size > 16) {
                    val oldest = networkHistory.keys.filter { it > 0L }.minOrNull()
                    if (oldest != null) networkHistory.remove(oldest)
                }
                changedGen = gen
            } else if (mask != 0) {
                currentFamilyMask = mask
            }
        }
        if (changedGen != null) {
            onPhysicalNetworkChanged(changedGen!!)
        }
    }

    private fun computeFamilyMask(lp: LinkProperties?): Int {
        if (lp == null) return 0
        var mask = MasqueNativeEngine.FAMILY_MASK_AUTHORITATIVE
        val hasV4 = lp.linkAddresses.any { la: LinkAddress ->
            val a = la.address
            a is Inet4Address && !a.isLoopbackAddress && !a.isLinkLocalAddress
        }
        val hasV6 = lp.linkAddresses.any { la: LinkAddress ->
            val a = la.address
            a is Inet6Address && !a.isLoopbackAddress && !a.isLinkLocalAddress && !a.isSiteLocalAddress
        }
        if (hasV4) mask = mask or MasqueNativeEngine.FAMILY_MASK_IPV4
        if (hasV6) mask = mask or MasqueNativeEngine.FAMILY_MASK_IPV6
        return mask
    }
}

internal object MasqueSocketBinder {
    private const val TAG = "MasqueSocketBinder"

    fun bind(
        descriptor: Int,
        expectedGeneration: Long,
        requireVpnProtection: Boolean,
        destroyed: () -> Boolean,
        monitor: MasquePhysicalNetworkMonitor,
        protect: (Int) -> Boolean
    ): Int {
        if (descriptor < 0 || expectedGeneration < 0 || destroyed()) {
            android.util.Log.w(TAG, "bind: rejected invalid args fd=$descriptor, gen=$expectedGeneration, destroyed=${destroyed()}")
            return MasqueNativeEngine.BIND_REJECTED
        }
        val curGen = monitor.currentGeneration()
        if (curGen != expectedGeneration && expectedGeneration != 0L) {
            android.util.Log.w(TAG, "bind: STALE curGen=$curGen != expectedGen=$expectedGeneration (fd=$descriptor)")
            return MasqueNativeEngine.BIND_STALE
        }
        if (requireVpnProtection) {
            val ok = try {
                protect(descriptor)
            } catch (e: Exception) {
                android.util.Log.e(TAG, "protect($descriptor) threw: ${e.message}", e)
                false
            }
            if (!ok) {
                android.util.Log.e(TAG, "protect($descriptor) returned false")
                return MasqueNativeEngine.BIND_REJECTED
            }
        }
        val network = monitor.networkForGeneration(expectedGeneration)
            ?: run {
                android.util.Log.w(TAG, "networkForGeneration($expectedGeneration) null, falling back to current")
                monitor.currentUnderlyingNetwork()
            }
            ?: return MasqueNativeEngine.BIND_BOUND

        val dupPfd = try {
            ParcelFileDescriptor.fromFd(descriptor)
        } catch (e: Exception) {
            android.util.Log.e(TAG, "ParcelFileDescriptor.fromFd($descriptor) failed: ${e.message}", e)
            return MasqueNativeEngine.BIND_REJECTED
        }
        return try {
            try {
                network.bindSocket(dupPfd.fileDescriptor)
                if (destroyed()) {
                    MasqueNativeEngine.BIND_REJECTED
                } else if (monitor.currentGeneration() != expectedGeneration && expectedGeneration != 0L) {
                    android.util.Log.w(TAG, "bind: generation shifted during bindSocket: ${monitor.currentGeneration()} != $expectedGeneration")
                    MasqueNativeEngine.BIND_STALE
                } else {
                    android.util.Log.d(TAG, "bind: successfully protected and bound fd=$descriptor to net=${network.networkHandle} gen=$expectedGeneration")
                    MasqueNativeEngine.BIND_BOUND
                }
            } catch (err: Exception) {
                android.util.Log.e(TAG, "network.bindSocket failed on fd=$descriptor: ${err.message}", err)
                val gone = isNetworkGone(err)
                when {
                    (monitor.currentGeneration() != expectedGeneration && expectedGeneration != 0L) || gone ->
                        MasqueNativeEngine.BIND_STALE
                    else -> MasqueNativeEngine.BIND_REJECTED
                }
            }
        } finally {
            try {
                dupPfd.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun isNetworkGone(err: Exception): Boolean {
        val cause = err.cause
        val errno = when {
            err is ErrnoException -> err.errno
            cause is ErrnoException -> cause.errno
            else -> -1
        }
        return errno == ANDROID_ENONET
    }
}
