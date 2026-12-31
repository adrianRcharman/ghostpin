package com.ghostpin.app

import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.domain.math.MapsLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class MapsRedirectResolverTest {

    @Test
    fun extractShortenedMapsUrl_ignoresPrecedingUnrelatedUrl() {
        val mixed = "Check http://127.0.0.1:8080/secret and https://maps.app.goo.gl/AbCdEf123"
        assertEquals("https://maps.app.goo.gl/AbCdEf123", MapsLinkParser.extractShortenedMapsUrl(mixed))
    }

    @Test
    fun isAllowedMapsUrl_blocksHttpNonAllowlistedAndPrivateIps() {
        val publicResolver: (String) -> Array<InetAddress> = {
            arrayOf(InetAddress.getByAddress(byteArrayOf(142.toByte(), 250.toByte(), 189.toByte(), 14.toByte())))
        }
        val resolver = MapsRedirectResolver(hostResolver = publicResolver)

        assertTrue(resolver.isAllowedMapsUrl("https://maps.app.goo.gl/xyz"))
        assertTrue(resolver.isAllowedMapsUrl("https://www.google.com/maps/place/Tokyo"))
        assertFalse(resolver.isAllowedMapsUrl("http://maps.app.goo.gl/xyz")) // HTTP rejected
        assertFalse(resolver.isAllowedMapsUrl("https://evil.example.com/maps")) // Unknown host rejected
        assertFalse(resolver.isAllowedMapsUrl("https://maps.app.goo.gl:8443/xyz")) // Non-443 rejected

        // Private / loopback / CGNAT IP blocking
        assertTrue(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("127.0.0.1")))
        assertTrue(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("10.0.0.5")))
        assertTrue(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("192.168.1.10")))
        assertTrue(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("169.254.169.254")))
        assertTrue(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("100.64.0.1")))
        assertFalse(MapsRedirectResolver.isDisallowedIp(InetAddress.getByName("8.8.8.8")))
    }
}
