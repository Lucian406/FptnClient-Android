package org.fptn.vpn.services.snichecker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SniFilterTest {

    @Test
    fun `geo directives are rejected in any casing or form`() {
        assertTrue(SniFilter.isGeoDirective("import_geosite:cn"))
        assertTrue(SniFilter.isGeoDirective("  IMPORT_GEOSITE:category@attr  "))
        assertTrue(SniFilter.isGeoDirective("import_geoip:ru"))
        assertTrue(SniFilter.isGeoDirective("import_geoip"))
        assertTrue(SniFilter.isGeoDirective("import_geosite"))
        assertTrue(SniFilter.isGeoDirective("\uFEFFimport_geosite:cn"))
    }

    @Test
    fun `normal hostnames are allowed`() {
        assertTrue(SniFilter.isAllowedSniLine("cdnjs.cloudflare.com"))
        assertTrue(SniFilter.isAllowedSniLine("  alice.yandex.ru  "))
        assertTrue(SniFilter.isAllowedSniLine("import_example.com"))
        assertFalse(SniFilter.isGeoDirective("cdnjs.cloudflare.com"))
        assertFalse(SniFilter.isGeoDirective("import_geo.example"))
        assertFalse(SniFilter.isGeoDirective(null))
    }

    @Test
    fun `blank lines and comments are not usable SNI values`() {
        assertFalse(SniFilter.isAllowedSniLine(""))
        assertFalse(SniFilter.isAllowedSniLine("   "))
        assertFalse(SniFilter.isAllowedSniLine("# comment"))
        assertFalse(SniFilter.isAllowedSniLine("import_geosite:cn"))
        assertFalse(SniFilter.isAllowedSniLine("import_geoip:ru"))
    }
}
