package rocks.aston.hongguotv.feature.settings.platform

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.AppRelease
import java.time.Instant

class UpdatePolicyTest {
    private val name = "0.2.206"
    private val url = "https://github.com/aston314/hongguo-tv-releases/releases/download/v$name/hongguo-tv-mpv-$name.apk"
    private fun manifest(urlValue: String = url, code: Long = 156, packageName: String = NativeUpdatePolicy.PACKAGE, minSdk: Int = 34) = """{"schema":1,"variant":"mpv","package_name":"$packageName","version_code":$code,"version_name":"$name","min_sdk":$minSdk,"size":49619403,"sha256":"${"a".repeat(64)}","download_url":"$urlValue","release_notes":"notes"}""".toByteArray()
    @Test fun pinnedPublicArtifactAndMirrors() {
        val parsed = NativeUpdatePolicy.parse(manifest(), NativeUpdatePolicy.PACKAGE, 155, "0.2.205", 34)
        assertEquals(156L, parsed.versionCode)
        assertEquals(url, NativeUpdatePolicy.sources(url).last())
        assertEquals(5, NativeUpdatePolicy.sources(url).size)
        listOf("http://github.com/aston314/hongguo-tv-releases/a.apk", "$url?token=a", "$url#part", url.replace("github.com", "github.com.evil.test"), url.replace("hongguo-tv-mpv", "hongguo-tv"), url.replace("v$name/", "v0.2.200/")).forEach { unsafe ->
            assertThrows(IllegalArgumentException::class.java) { NativeUpdatePolicy.parse(manifest(unsafe), NativeUpdatePolicy.PACKAGE, 155, "0.2.205", 34) }
        }
    }
    @Test fun rejectsWrongPackageDowngradeAndNewerAndroid() {
        assertThrows(IllegalArgumentException::class.java) { NativeUpdatePolicy.parse(manifest(), NativeUpdatePolicy.PACKAGE + ".debug", 155, "0.2.205", 34) }
        assertThrows(IllegalArgumentException::class.java) { NativeUpdatePolicy.parse(manifest(code = 154), NativeUpdatePolicy.PACKAGE, 155, "0.2.205", 34) }
        assertThrows(IllegalArgumentException::class.java) { NativeUpdatePolicy.parse(manifest(minSdk = 35), NativeUpdatePolicy.PACKAGE, 155, "0.2.205", 34) }
    }
    @Test fun archiveMustMatchInstalledSignerAndNewerExactManifest() {
        val release = NativeUpdatePolicy.parse(manifest(), NativeUpdatePolicy.PACKAGE, 155, "0.2.205", 34)
        fun matches(code: Long = 156, signer: Set<String> = setOf("trusted"), target: AppRelease = release) = NativeUpdatePolicy.matchingArchive(NativeUpdatePolicy.PACKAGE, 155, NativeUpdatePolicy.PACKAGE, code, name, target, setOf("trusted"), signer)
        assertTrue(matches())
        assertFalse(matches(signer = setOf("untrusted")))
        assertFalse(matches(signer = emptySet()))
        assertFalse(matches(code = 155))
        assertFalse(matches(target = release.copy(certificateSha256 = "different")))
    }
    @Test fun automaticIntervalIncludesClockRollback() {
        assertTrue(NativeUpdatePolicy.automaticCheckDue(100, 200))
        assertTrue(NativeUpdatePolicy.automaticCheckDue(100, 0))
        assertFalse(NativeUpdatePolicy.automaticCheckDue(1000, 999))
        assertTrue(NativeUpdatePolicy.automaticCheckDue(1 + NativeUpdatePolicy.CHECK_INTERVAL_MS, 1))
    }
    @Test fun announcementFiltersAreAndroidVersionAndTimeScoped() {
        val body = """{"schema":1,"channel":"stable","items":[
          {"id":"valid","enabled":true,"title":"Valid","before_version":"0.2.207","platforms":["android"],"published_at":"2026-12-01T00:00:00Z","action":{"type":"repair_playback","min_revision":9007199254740991}},
          {"id":"valid","enabled":true,"title":"Duplicate"},
          {"id":"disabled","enabled":false,"title":"Disabled"},
          {"id":"expired","enabled":true,"title":"Expired","expires_at":"2026-12-05T00:00:00Z"},
          {"id":"future","enabled":true,"title":"Future","published_at":"2026-12-07T00:00:00Z"},
          {"id":"webos","enabled":true,"title":"Other","platforms":["webos"]},
          {"id":"old","enabled":true,"title":"Old","before_version":"0.2.205"}
        ]}""".toByteArray()
        val items = parseAnnouncements(body, "0.2.205", Instant.parse("2026-12-06T00:00:00Z"))
        assertEquals(listOf("valid"), items.map { it.id })
        assertEquals("9007199254740991", items.single().action?.minimumRuleRevision)
    }
    @Test fun versionComparisonUsesNumericComponentsAndEqualIsExcluded() {
        assertTrue(versionBefore("0.2.9", "0.2.10"))
        assertFalse(versionBefore("0.2.10", "0.2.9"))
        assertFalse(versionBefore("v0.2.10-native", "0.2.10"))
        assertTrue(versionBefore("unknown", "0.2.10"))
    }
}
