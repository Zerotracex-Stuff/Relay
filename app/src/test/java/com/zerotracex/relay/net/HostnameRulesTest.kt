package com.zerotracex.relay.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostnameRulesTest {
    @Test
    fun sanitizeBaseDerivesALabelFromSiteOrFolderNames() {
        assertEquals("my-portfolio", HostnameRules.sanitizeBase("My Portfolio!.zip"))
        assertEquals("site", HostnameRules.sanitizeBase("___"))
        assertEquals("caf-2026", HostnameRules.sanitizeBase("Café 2026"))
        assertEquals("a-b", HostnameRules.sanitizeBase("  --A---B--  "))
        assertTrue(HostnameRules.sanitizeBase("x".repeat(100)).length <= 63)
    }

    @Test
    fun validateInputAcceptsLabelsAndStripsTheLocalSuffix() {
        assertEquals("portfolio" to null, HostnameRules.validateInput("portfolio"))
        assertEquals("my-site" to null, HostnameRules.validateInput("My-Site.local"))
        assertEquals("site2" to null, HostnameRules.validateInput("  SITE2  "))
        assertEquals("a" to null, HostnameRules.validateInput("a"))
    }

    @Test
    fun validateInputRejectsBadLabels() {
        val invalid = listOf(
            "",
            "   ",
            "two.labels",
            "-start",
            "end-",
            "bad_name",
            "bad name",
            "café",
            "x".repeat(64),
        )
        invalid.forEach { input ->
            val (label, error) = HostnameRules.validateInput(input)
            assertNull("expected rejection for \"$input\"", label)
            assertNotNull("expected an error for \"$input\"", error)
        }
    }

    @Test
    fun hostAndLabelFromHostRoundTrip() {
        assertEquals("portfolio.local", HostnameRules.host("portfolio"))
        assertEquals("portfolio", HostnameRules.labelFromHost("Portfolio.LOCAL."))
        assertEquals("", HostnameRules.labelFromHost("not a host"))
        assertTrue(HostnameRules.isAdvertisable("portfolio.local"))
        assertFalse(HostnameRules.isAdvertisable("bad_host.local"))
    }

    @Test
    fun localhostAliasesRouteToSitesWithoutLan() {
        val sites = listOf(
            RoutableSite("one", "portfolio.local"),
            RoutableSite("two", "shop.local"),
        )
        assertEquals("one", HostRouting.matchSite("portfolio.localhost", sites)?.siteId)
        assertEquals("two", HostRouting.matchSite("SHOP.localhost.:80", sites)?.siteId)
        assertNull(HostRouting.matchSite("unknown.localhost", sites))
        assertNull(HostRouting.matchSite("portfolio.localhost.example", sites))

        assertTrue(HostRouting.isLoopback("localhost:80"))
        assertTrue(HostRouting.isLoopback("127.0.0.1"))
        assertTrue(HostRouting.isLoopback("[::1]:80"))
        assertFalse(HostRouting.isLoopback("192.168.1.24"))
        assertFalse(HostRouting.isLoopback("portfolio.localhost"))
    }

    @Test
    fun localAccessBuildsOnPhoneUrlsAndPaths() {
        assertEquals("we.localhost", LocalAccess.hostnameFor("we.local"))
        assertEquals("http://we.localhost", LocalAccess.url("we.local", 80))
        assertEquals("http://we.localhost:8080", LocalAccess.url("we.local", 8080))
        assertEquals("/__relay/local/abc/", LocalAccess.path("abc"))

        assertEquals("abc" to "/", LocalAccess.parse("/__relay/local/abc/"))
        assertEquals("abc" to "/", LocalAccess.parse("/__relay/local/abc"))
        assertEquals("abc" to "/assets/app.js", LocalAccess.parse("/__relay/local/abc/assets/app.js"))
        assertNull(LocalAccess.parse("/assets/app.js"))
        assertNull(LocalAccess.parse("/__relay/local/"))
        assertNull(LocalAccess.parse("/__relay/local//x"))
    }

    @Test
    fun nextAvailableUsesTheNameOrTheNextFreeNumber() {
        assertEquals("portfolio", HostnameRules.nextAvailable("portfolio", emptySet()))
        assertEquals("portfolio2", HostnameRules.nextAvailable("portfolio", setOf("portfolio")))
        assertEquals("portfolio3", HostnameRules.nextAvailable("portfolio", setOf("portfolio", "portfolio2")))
        assertEquals("portfolio2", HostnameRules.nextAvailable("portfolio", setOf("portfolio", "portfolio3")))
        assertEquals("portfolio3", HostnameRules.nextAvailable("portfolio2", setOf("portfolio2")))
        assertEquals("portfolio2", HostnameRules.nextAvailable("Portfolio.local", setOf("portfolio.local")))
    }

    @Test
    fun nextAvailableKeepsNumberedResultsWithinSixtyThreeCharacters() {
        val base = "a".repeat(63)
        val second = HostnameRules.nextAvailable(base, setOf(base))
        assertEquals(63, second.length)
        assertTrue(second.endsWith("2"))
        assertTrue(Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$").matches(second))
        assertFalse(second == base)

        val third = HostnameRules.nextAvailable(base, setOf(base, second))
        assertEquals(63, third.length)
        assertTrue(third.endsWith("3"))
        assertFalse(third == second)
    }

    @Test
    fun urlFormatOmitsStandardPortAndKeepsCustomPorts() {
        assertEquals("http://portfolio.local", UrlFormat.origin("portfolio.local", 80))
        assertEquals("http://portfolio.local:8080", UrlFormat.origin("portfolio.local", 8080))
        assertEquals("http://192.168.1.24", UrlFormat.origin("192.168.1.24", 80))
        assertEquals("http://192.168.1.24:3000", UrlFormat.origin("192.168.1.24", 3000))
        assertEquals("http://[fe80::1]:8080", UrlFormat.origin("fe80::1", 8080))
    }

    @Test
    fun hostHeaderRoutingStripsPortCaseAndTrailingDot() {
        assertEquals("portfolio.local", HostRouting.hostOnly("Portfolio.LOCAL.:80"))
        assertEquals("portfolio.local", HostRouting.hostOnly("portfolio.local"))
        assertEquals("portfolio.local", HostRouting.hostOnly(" portfolio.local. "))
        assertEquals("192.168.1.24", HostRouting.hostOnly("192.168.1.24:8080"))
        assertEquals("", HostRouting.hostOnly(null))

        val sites = listOf(
            RoutableSite("one", "portfolio.local"),
            RoutableSite("two", "shop.local"),
        )
        assertEquals("one", HostRouting.matchSite("portfolio.local:80", sites)?.siteId)
        assertEquals("two", HostRouting.matchSite("SHOP.local.", sites)?.siteId)
        assertNull(HostRouting.matchSite("192.168.1.24:80", sites))
        assertNull(HostRouting.matchSite("unknown.local", sites))
        assertNull(HostRouting.matchSite(null, sites))
    }

    @Test
    fun directAddressHostsAreToldApartFromNames() {
        assertTrue(HostRouting.isLocalOrIp("192.168.1.24:80"))
        assertTrue(HostRouting.isLocalOrIp("127.0.0.1"))
        assertTrue(HostRouting.isLocalOrIp("localhost:8080"))
        assertTrue(HostRouting.isLocalOrIp("[::1]:80"))
        assertTrue(HostRouting.isLocalOrIp(null))
        assertFalse(HostRouting.isLocalOrIp("portfolio.local"))
        assertFalse(HostRouting.isLocalOrIp("192.168.1"))
        assertFalse(HostRouting.isLocalOrIp("example.com"))
    }
}
