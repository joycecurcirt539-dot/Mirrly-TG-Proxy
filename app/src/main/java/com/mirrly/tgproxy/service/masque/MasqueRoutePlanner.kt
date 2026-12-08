/*
 * Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
 * Copyright (c) 2026 GeorgeXie2333
 * Adapted for Mirrly TG Proxy.
 */

package com.mirrly.tgproxy.service.masque

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Android 13+ can express route exclusions directly (`excludeRoute`).
 * Older Android releases require subtracting excluded LAN subnets from `0.0.0.0/0`
 * and `::/0` to produce positive complement VPN routes.
 */
internal object MasqueRoutePlanner {
    private const val MAX_GENERATED_ROUTES = 256

    private val lanExclusions = listOf(
        MasqueCidrBlock.parse("10.0.0.0/8"),
        MasqueCidrBlock.parse("172.16.0.0/12"),
        MasqueCidrBlock.parse("192.168.0.0/16"),
        MasqueCidrBlock.parse("169.254.0.0/16"),
        MasqueCidrBlock.parse("fc00::/7"),
        MasqueCidrBlock.parse("fe80::/10")
    )

    data class RoutePlan(
        val included: List<MasqueCidrBlock>,
        val excluded: List<MasqueCidrBlock>
    )

    fun plan(
        includeIpv4: Boolean,
        includeIpv6: Boolean,
        allowLan: Boolean,
        supportsRouteExclusion: Boolean
    ): RoutePlan {
        val defaults = buildList {
            if (includeIpv4) add(MasqueCidrBlock.parse("0.0.0.0/0"))
            if (includeIpv6) add(MasqueCidrBlock.parse("::/0"))
        }
        val exclusions = if (allowLan) {
            lanExclusions.filter { (it.isIpv4 && includeIpv4) || (it.isIpv6 && includeIpv6) }
        } else {
            emptyList()
        }

        if (supportsRouteExclusion || exclusions.isEmpty()) {
            return RoutePlan(included = defaults, excluded = exclusions)
        }

        var included = defaults
        for (exclusion in exclusions) {
            included = included.flatMap { route -> route.subtract(exclusion) }
            if (included.size > MAX_GENERATED_ROUTES) {
                return RoutePlan(included = defaults, excluded = emptyList())
            }
        }
        return RoutePlan(included = included, excluded = emptyList())
    }
}

internal class MasqueCidrBlock private constructor(
    val address: InetAddress,
    val prefixLength: Int
) {
    val isIpv4: Boolean get() = address is Inet4Address
    val isIpv6: Boolean get() = address is Inet6Address

    fun subtract(exclusion: MasqueCidrBlock): List<MasqueCidrBlock> {
        if (!overlaps(exclusion)) return listOf(this)
        if (exclusion.contains(this)) return emptyList()
        if (!contains(exclusion)) return listOf(this)

        val retained = mutableListOf<MasqueCidrBlock>()
        var current = this
        while (current.prefixLength < exclusion.prefixLength) {
            val (left, right) = current.split()
            if (left.contains(exclusion)) {
                retained.add(right)
                current = left
            } else {
                retained.add(left)
                current = right
            }
        }
        return retained
    }

    private fun overlaps(other: MasqueCidrBlock): Boolean =
        address.javaClass == other.address.javaClass &&
            (contains(other) || other.contains(this))

    private fun contains(other: MasqueCidrBlock): Boolean {
        if (address.javaClass != other.address.javaClass || prefixLength > other.prefixLength) {
            return false
        }
        val a = address.address
        val b = other.address.address
        val fullBytes = prefixLength / 8
        for (i in 0 until fullBytes) {
            if (a[i] != b[i]) return false
        }
        val remBits = prefixLength % 8
        if (remBits == 0) return true
        val mask = 0xFF shl (8 - remBits)
        return (a[fullBytes].toInt() and mask) == (b[fullBytes].toInt() and mask)
    }

    private fun split(): Pair<MasqueCidrBlock, MasqueCidrBlock> {
        val nextPrefix = prefixLength + 1
        val leftBytes = maskedBytes(address.address, prefixLength)
        val rightBytes = leftBytes.copyOf()
        val byteIndex = prefixLength / 8
        val bitIndex = 7 - (prefixLength % 8)
        rightBytes[byteIndex] = (rightBytes[byteIndex].toInt() or (1 shl bitIndex)).toByte()
        return MasqueCidrBlock(InetAddress.getByAddress(leftBytes), nextPrefix) to
            MasqueCidrBlock(InetAddress.getByAddress(rightBytes), nextPrefix)
    }

    companion object {
        fun parse(cidr: String): MasqueCidrBlock {
            val parts = cidr.split('/', limit = 2)
            val addr = InetAddress.getByName(parts[0])
            val prefix = parts[1].toInt()
            val maxBits = if (addr is Inet4Address) 32 else 128
            require(prefix in 0..maxBits) { "Invalid prefix $prefix for $cidr" }
            val normalized = maskedBytes(addr.address, prefix)
            return MasqueCidrBlock(InetAddress.getByAddress(normalized), prefix)
        }

        private fun maskedBytes(raw: ByteArray, prefix: Int): ByteArray {
            val out = raw.copyOf()
            val fullBytes = prefix / 8
            val remBits = prefix % 8
            if (fullBytes < out.size) {
                if (remBits > 0) {
                    val mask = 0xFF shl (8 - remBits)
                    out[fullBytes] = (out[fullBytes].toInt() and mask).toByte()
                    for (i in fullBytes + 1 until out.size) out[i] = 0
                } else {
                    for (i in fullBytes until out.size) out[i] = 0
                }
            }
            return out
        }
    }
}
