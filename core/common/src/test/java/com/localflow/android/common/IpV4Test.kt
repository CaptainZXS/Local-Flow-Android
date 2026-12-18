package com.localflow.android.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpV4Test {
    @Test
    fun acceptsAndNormalizesUnicastIpv4() {
        assertEquals("192.168.0.104", IpV4.normalizeOrNull("192.168.0.104"))
        assertEquals("192.168.0.104", IpV4.normalizeOrNull("  192.168.0.104  "))
        assertEquals("192.168.0.255", IpV4.normalizeOrNull("192.168.0.255"))
        assertEquals("169.254.1.2", IpV4.normalizeOrNull("169.254.1.2"))
        assertEquals("10.0.0.1", IpV4.normalizeOrNull("10.0.0.1"))
        assertEquals("1.2.3.4", IpV4.normalizeOrNull("1.2.3.4"))
    }

    @Test
    fun rejectsDocumentedInvalidForms() {
        val invalid = listOf(
            "", "   ", null, "192.168.0.0/24", "10.0.0.1/32", "::1", "2001:db8::1",
            "0.0.0.0", "127.0.0.1", "127.1.2.3", "224.0.0.1", "239.255.255.255",
            "255.255.255.255", "256.1.1.1", "192.168.0", "192.168.0.1.1",
            "192.168.001.1", "01.2.3.4", "192.168.0.", ".192.168.0.1",
            "192.168.0.-1", "192.168.0.a", " 192.168.0.1 2",
            "1e2.0.0.1", "0x7f.0.0.1",
        )
        invalid.forEach { input ->
            assertFalse("Expected invalid: $input", IpV4.isValid(input))
            assertNull("Expected null normalize: $input", IpV4.normalizeOrNull(input))
        }
    }

    @Test
    fun validationMessagesAreUnderstandable() {
        val cases = mapOf(
            "" to "Enter an IPv4 address.",
            "192.168.0.0/24" to "Subnets and CIDR ranges are not supported. Enter a single IPv4 host address.",
            "::1" to "IPv6 addresses are not supported. Enter an IPv4 address.",
        )
        cases.forEach { (input, expected) ->
            val result = IpV4.validate(input)
            assertTrue(result is IpV4.Result.Invalid)
            assertEquals(expected, (result as IpV4.Result.Invalid).reason)
        }
        val leadingZero = IpV4.validate("192.168.001.1")
        assertEquals("Leading zeros are not allowed in IPv4 addresses.", (leadingZero as IpV4.Result.Invalid).reason)
        val octet = IpV4.validate("256.1.1.1")
        assertEquals("Each IPv4 octet must be between 0 and 255.", (octet as IpV4.Result.Invalid).reason)
    }

    @Test
    fun parsesBytesWithoutDns() {
        assertEquals(listOf(192.toByte(), 168.toByte(), 0.toByte(), 104.toByte()).map { it.toInt() },
            IpV4.parseBytes("192.168.0.104")!!.map { it.toInt() })
        assertNull(IpV4.parseBytes("example.com"))
    }

    @Test
    fun validatesOptionalPorts() {
        assertEquals(IpV4.PortResult.Valid(null), IpV4.validateOptionalPort(null))
        assertEquals(IpV4.PortResult.Valid(null), IpV4.validateOptionalPort(""))
        assertEquals(IpV4.PortResult.Valid(null), IpV4.validateOptionalPort("  "))
        assertEquals(IpV4.PortResult.Valid(null), IpV4.validateOptionalPort("0"))
        assertEquals(IpV4.PortResult.Valid(1), IpV4.validateOptionalPort("1"))
        assertEquals(IpV4.PortResult.Valid(65535), IpV4.validateOptionalPort(" 65535 "))
        assertTrue(IpV4.validateOptionalPort("65536") is IpV4.PortResult.Invalid)
        assertTrue(IpV4.validateOptionalPort("-1") is IpV4.PortResult.Invalid)
        assertTrue(IpV4.validateOptionalPort("80a") is IpV4.PortResult.Invalid)
        assertTrue(IpV4.validateOptionalPort("999999") is IpV4.PortResult.Invalid)
    }

    @Test
    fun idsAre16LowercaseHex() {
        val id = RuleIds.newId()
        assertEquals(16, id.length)
        assertTrue(RuleIds.isValidShape(id))
        val ids = (1..100).map { RuleIds.newId() }.toSet()
        assertEquals(100, ids.size)
    }

    @Test
    fun packageNameValidation() {
        assertTrue(PackageNames.isValid("com.android.chrome"))
        assertTrue(PackageNames.isValid("com.example.my_app"))
        assertFalse(PackageNames.isValid("single"))
        assertFalse(PackageNames.isValid("com..example"))
        assertFalse(PackageNames.isValid("com.1example.app"))
        assertFalse(PackageNames.isValid(""))
        assertFalse(PackageNames.isValid("com.example-app"))
    }

    @Test
    fun timeIsoRoundTrip() {
        val ms = 1797500000000L
        val iso = TimeFormatter.toIso(ms)
        assertEquals(ms, TimeFormatter.parseIsoToMillis(iso))
        assertNull(TimeFormatter.parseIsoToMillis("not-a-date"))
        assertNotNull(TimeFormatter.formatTimeOfDay(ms))
    }
}
