package com.mirrly.tgproxy.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException

class WorkerPingTesterDnsTest {

    @Test
    fun resolvesAnycastFallbackWhenSystemDnsFailsForWorkersAndFlowseal() {
        val workerIps = WorkerPingTester.resolveWithAnycastFallback("my-relay.workers.dev") {
            throw UnknownHostException("blocked by ISP DNS")
        }
        assertTrue("Should return Cloudflare Anycast IPs", workerIps.isNotEmpty())
        assertTrue(workerIps.all { it is Inet4Address })

        val flowsealIps = WorkerPingTester.resolveWithAnycastFallback("kws2.sadnews.co.uk") {
            emptyList()
        }
        assertTrue("Should return Cloudflare Anycast IPs for Flowseal", flowsealIps.isNotEmpty())
    }

    @Test
    fun filtersBogonAddressesAndPrioritizesIpv4BeforeIpv6() {
        val resolved = WorkerPingTester.resolveWithAnycastFallback("user-worker.workers.dev") {
            listOf(
                InetAddress.getByName("127.0.0.1"),
                InetAddress.getByName("10.0.0.1"),
                InetAddress.getByName("2606:4700:3033::ac43:999f"),
                InetAddress.getByName("172.67.153.159")
            )
        }
        assertFalse(resolved.any { it.isLoopbackAddress || it.isSiteLocalAddress })
        val firstV6Idx = resolved.indexOfFirst { it !is Inet4Address }
        val lastV4Idx = resolved.indexOfLast { it is Inet4Address }
        assertTrue("All IPv4 candidates must precede IPv6", lastV4Idx in 0 until firstV6Idx)
        assertEquals("172.67.153.159", resolved.first().hostAddress)
    }

    @Test(expected = UnknownHostException::class)
    fun nonCloudflareHostWithoutSystemResultsStillThrowsUnknownHost() {
        WorkerPingTester.resolveWithAnycastFallback("example.org") { emptyList() }
    }
}
