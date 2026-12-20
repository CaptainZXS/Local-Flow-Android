package com.localflow.android.data.bundle

import com.localflow.android.common.EngineResult
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.AppRule
import com.localflow.android.model.IpPolicy
import com.localflow.android.model.IpRule
import com.localflow.android.model.OperatingMode
import com.localflow.android.model.PackageBaseline
import com.localflow.android.model.Settings
import com.localflow.android.model.TunnelScope
import com.localflow.android.model.VpnPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BundleCodecTest {
    private val settings = Settings(
        logLevel = "warn",
        notifyOnFailure = false,
        autoRecovery = false,
        foregroundPollSeconds = 45,
        backgroundCheckMinutes = 60,
        operatingMode = OperatingMode.MONITOR,
        tunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
        diagnosticTimeoutMs = 3000,
        udpProbeDefaultEnabled = true,
    )

    private val ipRules = listOf(
        IpRule(
            id = "0123456789abcdef", name = "MediaServer", ip = "192.168.0.104", port = 8096,
            policy = IpPolicy.BYPASS_VPN, description = "LAN media", enabled = true,
            createdAtEpochMs = 1_700_000_000_000, updatedAtEpochMs = 1_700_000_100_000,
        ),
        IpRule(
            id = "1111111111111111", name = "Planned", ip = "10.0.0.5", port = null,
            policy = IpPolicy.THROUGH_VPN, description = "", enabled = false,
            createdAtEpochMs = 1_700_000_000_000, updatedAtEpochMs = 1_700_000_000_000,
        ),
    )

    private val appRules = listOf(
        AppRule(
            id = "aaaaaaaaaaaaaaaa", name = "Chrome", packageName = "com.android.chrome",
            networkPolicy = NetworkPolicy.WIFI_ONLY, vpnPolicy = VpnPolicy.BYPASS_VPN, description = "Browser", enabled = true,
            baseline = PackageBaseline(1300, "130.0.1", 1_700_000_000_000),
            createdAtEpochMs = 1_700_000_000_000, updatedAtEpochMs = 1_700_000_000_000,
        ),
    )

    @Test
    fun roundTripPreservesSettingsRulesAndAppPolicies() {
        val json = BundleCodec.encode(settings, ipRules, appRules, exportedAtMs = 1_700_000_500_000)
        assertTrue(json.contains("\"app\": \"LocalFlow\""))
        assertTrue(json.contains("\"version\": 1"))
        assertTrue(json.contains("\"exportedAt\""))
        assertFalse(json.contains("reachable"))
        assertFalse(json.contains("ROUTE_APPLIED"))
        val decoded = BundleCodec.decodeString(json, nowMs = 1_800_000_000_000)
        assertTrue(decoded is EngineResult.Success)
        val bundle = (decoded as EngineResult.Success).value
        assertEquals(settings, bundle.settings)
        assertEquals(ipRules, bundle.ipRules)
        assertEquals(appRules, bundle.appRules)
        assertEquals(0, bundle.skippedIpRules)
        assertEquals(0, bundle.skippedAppRules)
        assertEquals(0, bundle.skippedWindowsAppRules)
        assertTrue(bundle.repairs.isEmpty())
        assertTrue(bundle.warnings.isEmpty())
    }

    @Test
    fun ignoresUnknownFields() {
        val json = """
            {
              "app": "LocalFlow",
              "version": 1,
              "exportedAt": "2026-12-18T00:00:00Z",
              "futureTopLevel": {"nested": true},
              "config": {
                "version": 1,
                "unknownConfigKey": 42,
                "settings": {
                  "logLevel": "debug",
                  "pollSeconds": 15,
                  "futureSetting": "ignored",
                  "startWithWindows": false
                }
              },
              "rules": [
                {
                  "id": "0123456789abcdef",
                  "ip": " 192.168.0.104 ",
                  "name": "",
                  "policy": "BYPASS_VPN",
                  "enabled": true,
                  "unknownRuleField": "ignored"
                }
              ],
              "appRules": [],
              "unknownArray": [1, 2, 3]
            }
        """.trimIndent()
        val result = BundleCodec.decodeString(json, nowMs = 2000)
        assertTrue(result is EngineResult.Success)
        val bundle = (result as EngineResult.Success).value
        assertEquals("debug", bundle.settings.logLevel)
        assertEquals(15, bundle.settings.foregroundPollSeconds)
        assertEquals(1, bundle.ipRules.size)
        assertEquals("192.168.0.104", bundle.ipRules[0].ip)
        assertEquals("192.168.0.104", bundle.ipRules[0].name)
        assertEquals(2000L, bundle.ipRules[0].createdAtEpochMs)
        assertTrue(bundle.repairs.isEmpty())
    }

    @Test
    fun windowsBundleImportsSharedFieldsAndSkipsExecutableAppRules() {
        val json = """
            {
              "app": "LocalFlow",
              "version": 1,
              "exportedAt": "2026-12-18T00:00:00Z",
              "config": {
                "version": 1,
                "settings": {
                  "startWithWindows": true,
                  "startMinimized": false,
                  "monitorInBackground": true,
                  "autoRecovery": false,
                  "logLevel": "warning",
                  "pollSeconds": 45,
                  "notifyOnFailure": false
                }
              },
              "rules": [
                {"id": "0123456789abcdef", "name": "NAS", "ip": "192.168.1.20", "port": 5000, "policy": "BYPASS_VPN", "description": "", "enabled": true, "createdAt": "2026-12-18T00:00:00Z", "updatedAt": "2026-12-18T00:00:00Z"}
              ],
              "appRules": [
                {"id": "aaaaaaaaaaaaaaaa", "name": "Game", "path": "C:\\Games\\game.exe", "policy": "WI-FI_ONLY", "description": "", "enabled": true, "fileSize": 123, "fileModTime": 456, "createdAt": "2026-12-18T00:00:00Z", "updatedAt": "2026-12-18T00:00:00Z"}
              ]
            }
        """.trimIndent()
        val result = BundleCodec.decodeString(json, nowMs = 1000)
        assertTrue(result is EngineResult.Success)
        val bundle = (result as EngineResult.Success).value
        assertEquals("warn", bundle.settings.logLevel)
        assertEquals(45, bundle.settings.foregroundPollSeconds)
        assertFalse(bundle.settings.autoRecovery)
        assertFalse(bundle.settings.notifyOnFailure)
        assertEquals(OperatingMode.MONITOR, bundle.settings.operatingMode)
        assertEquals(1, bundle.ipRules.size)
        assertEquals(0, bundle.appRules.size)
        assertEquals(1, bundle.skippedWindowsAppRules)
        assertTrue(bundle.warnings.any { it.contains("Windows-only") })
        assertTrue(bundle.repairs.any { it.contains("warning") })
    }

    @Test
    fun sanitizesInvalidAndDuplicateEntriesWithCounts() {
        val json = """
            {
              "app": "LocalFlow",
              "version": 1,
              "config": {"version": 1, "settings": {"operatingMode": "LOCALFLOW_VPN", "tunnelScope": "ONLY_THROUGH_VPN"}},
              "rules": [
                {"ip": "192.168.0.104", "policy": "BYPASS_VPN"},
                {"ip": "192.168.0.104", "policy": "BYPASS_VPN"},
                {"ip": "not-an-ip", "policy": "BYPASS_VPN"},
                {"ip": "10.0.0.1", "policy": "SOMETHING_ELSE", "port": 70000}
              ],
              "appRules": [
                {"packageName": "com.example.app", "policy": "WI-FI_ONLY", "baseline": {"versionCode": 5, "versionName": "1.0"}},
                {"packageName": "com.example.app", "policy": "DEFAULT"},
                {"packageName": "Invalid Package!", "policy": "DEFAULT"},
                {"name": "No target"}
              ]
            }
        """.trimIndent()
        val result = BundleCodec.decodeString(json, nowMs = 5000)
        assertTrue(result is EngineResult.Success)
        val bundle = (result as EngineResult.Success).value
        assertEquals(2, bundle.ipRules.size)
        assertEquals(2, bundle.skippedIpRules)
        assertEquals(IpPolicy.BYPASS_VPN, bundle.ipRules.first { it.ip == "10.0.0.1" }.policy)
        assertEquals(null, bundle.ipRules.first { it.ip == "10.0.0.1" }.port)
        assertEquals(1, bundle.appRules.size)
        assertEquals(NetworkPolicy.WIFI_ONLY, bundle.appRules.single().networkPolicy)
        assertEquals(VpnPolicy.BYPASS_VPN, bundle.appRules.single().vpnPolicy)
        assertEquals(3, bundle.skippedAppRules)
        assertEquals(OperatingMode.MONITOR, bundle.settings.operatingMode)
        assertEquals(TunnelScope.ONLY_THROUGH_VPN, bundle.settings.tunnelScope)
        assertTrue(bundle.repairs.any { it.contains("operating mode") })
        assertFalse(bundle.repairs.any { it.contains("tunnel scope") })
        assertTrue(bundle.repairs.any { it.contains("out-of-range") })
        assertTrue(bundle.repairs.any { it.contains("unknown IP-rule policy") })
    }

    @Test
    fun rejectsMalformedWrongAppAndUnsupportedVersions() {
        val malformed = BundleCodec.decodeString("{not json")
        assertTrue(malformed is EngineResult.Failure)
        assertTrue((malformed as EngineResult.Failure).error is LocalFlowError.Validation)

        val wrongApp = BundleCodec.decodeString("""{"app":"OtherProduct","version":1}""")
        assertTrue(wrongApp is EngineResult.Failure)
        assertTrue((wrongApp as EngineResult.Failure).error.userMessage.contains("not created by LocalFlow"))

        val futureVersion = BundleCodec.decodeString("""{"app":"LocalFlow","version":2}""")
        assertTrue(futureVersion is EngineResult.Failure)
        assertTrue((futureVersion as EngineResult.Failure).error.userMessage.contains("version 2"))

        val futureConfig = BundleCodec.decodeString("""{"app":"LocalFlow","version":1,"config":{"version":3}}""")
        assertTrue(futureConfig is EngineResult.Failure)

        val emptyApp = BundleCodec.decodeString("""{"app":"","version":1,"rules":[]}""")
        assertTrue(emptyApp is EngineResult.Success)
    }

    @Test
    fun enforcesRawRuleLimitsAndAppRuleTruncation() {
        val tooManyIp = buildString {
            append("""{"app":"LocalFlow","version":1,"rules":[""")
            repeat(Limits.MAX_RAW_BUNDLE_IP_RULES + 1) { index ->
                if (index > 0) append(',')
                append("""{"ip":"10.0.${(index / 250) % 250}.${index % 250 + 1}"}""")
            }
            append("]}")
        }
        val ipResult = BundleCodec.decodeString(tooManyIp)
        assertTrue(ipResult is EngineResult.Failure)
        assertTrue((ipResult as EngineResult.Failure).error.userMessage.contains("maximum is 2048"))

        val tooManyApps = buildString {
            append("""{"app":"LocalFlow","version":1,"appRules":[""")
            repeat(Limits.MAX_RAW_BUNDLE_APP_RULES + 1) { index ->
                if (index > 0) append(',')
                append("""{"packageName":"com.example.app$index"}""")
            }
            append("]}")
        }
        val appResult = BundleCodec.decodeString(tooManyApps)
        assertTrue(appResult is EngineResult.Failure)
        assertTrue((appResult as EngineResult.Failure).error.userMessage.contains("maximum is 4096"))

        val truncation = buildString {
            append("""{"app":"LocalFlow","version":1,"appRules":[""")
            repeat(260) { index ->
                if (index > 0) append(',')
                append("""{"packageName":"com.example.app$index"}""")
            }
            append("]}")
        }
        val truncatedResult = BundleCodec.decodeString(truncation)
        assertTrue(truncatedResult is EngineResult.Success)
        val bundle = (truncatedResult as EngineResult.Success).value
        assertEquals(256, bundle.appRules.size)
        assertEquals(4, bundle.truncatedAppRules)
    }

    @Test
    fun rejectsOversizedPayload() {
        val huge = "x".repeat(Limits.MAX_IMPORT_BYTES + 1)
        val result = BundleCodec.decodeString(huge)
        assertTrue(result is EngineResult.Failure)
        assertTrue((result as EngineResult.Failure).error.userMessage.contains("larger than 2 MiB"))
    }

    @Test
    fun exportedJsonOmitsRuntimeAndSensitiveFields() {
        val json = BundleCodec.encode(settings, ipRules, appRules)
        assertNotNull(json)
        listOf("status", "ROUTE_APPLIED", "logs", "history", "password", "token", "ssid", "bssid").forEach { forbidden ->
            assertFalse("Bundle should not contain $forbidden", json.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun independentPolicyDimensionsRoundTripAndLegacyValuesMapConservatively() {
        val json = BundleCodec.encode(
            settings,
            ipRules,
            listOf(
                AppRule(
                    id = "aaaaaaaaaaaaaaaa", name = "WiFiThrough", packageName = "com.example.wifi",
                    networkPolicy = NetworkPolicy.WIFI_ONLY, vpnPolicy = VpnPolicy.THROUGH_VPN,
                    createdAtEpochMs = 1, updatedAtEpochMs = 1,
                ),
            ),
            exportedAtMs = 10,
        )
        val decoded = (BundleCodec.decodeString(json, nowMs = 20) as EngineResult.Success).value
        assertEquals(NetworkPolicy.WIFI_ONLY, decoded.appRules.single().networkPolicy)
        assertEquals(VpnPolicy.THROUGH_VPN, decoded.appRules.single().vpnPolicy)

        val legacy = """
            {"app":"LocalFlow","version":1,"appRules":[
              {"packageName":"com.example.through","policy":"THROUGH_VPN"},
              {"packageName":"com.example.wifi","policy":"WI-FI_ONLY"},
              {"packageName":"com.example.default","policy":"DEFAULT"},
              {"packageName":"com.example.explicit","policy":"DEFAULT","networkPolicy":"MOBILE_DATA_ONLY","vpnPolicy":"BYPASS_VPN"}
            ]}
        """.trimIndent()
        val legacyBundle = (BundleCodec.decodeString(legacy, nowMs = 30) as EngineResult.Success).value
        val byPkg = legacyBundle.appRules.associateBy { it.packageName }
        assertEquals(NetworkPolicy.SYSTEM_DEFAULT, byPkg.getValue("com.example.through").networkPolicy)
        assertEquals(VpnPolicy.THROUGH_VPN, byPkg.getValue("com.example.through").vpnPolicy)
        assertEquals(NetworkPolicy.WIFI_ONLY, byPkg.getValue("com.example.wifi").networkPolicy)
        assertEquals(VpnPolicy.BYPASS_VPN, byPkg.getValue("com.example.wifi").vpnPolicy)
        assertEquals(NetworkPolicy.SYSTEM_DEFAULT, byPkg.getValue("com.example.default").networkPolicy)
        assertEquals(VpnPolicy.DEFAULT, byPkg.getValue("com.example.default").vpnPolicy)
        assertEquals(NetworkPolicy.MOBILE_DATA_ONLY, byPkg.getValue("com.example.explicit").networkPolicy)
        assertEquals(VpnPolicy.BYPASS_VPN, byPkg.getValue("com.example.explicit").vpnPolicy)
    }
}
