package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavProfileTransferTest {

    @Test
    fun excludesGoogleMapsAndCocchiOnly() {
        assertTrue(NavExcludedPackages.isExcluded("com.google.android.apps.maps"))
        assertTrue(NavExcludedPackages.isExcluded("jp.pioneer.cocchi"))
        assertFalse(NavExcludedPackages.isExcluded("jp.co.toyotaconnected.tlbsapp"))
        assertFalse(NavExcludedPackages.isExcluded("jp.co.yahoo.android.apps.navi"))
        assertFalse(NavExcludedPackages.isExcluded(null))
        assertFalse(NavExcludedPackages.isExcluded("   "))
    }

    @Test
    fun buildExportJsonIncludesMetadataProfilesSamplesAndIconPreviews() {
        val device = NavExportDeviceInfo(
            manufacturer = "Google",
            model = "Pixel 9",
            androidRelease = "15",
            sdkInt = 35,
            appVersionName = "1.0.5",
            appVersionCode = 5L,
            aaVersionName = "13.5",
            aaVersionCode = 13500L,
        )
        val movilink = NavProfile(
            id = "builtin_movilink",
            packageName = "jp.co.toyotaconnected.tlbsapp",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_BUILTIN,
            iconHashMap = mapOf("00ff00ff00ff00ff" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT)),
        )
        val excludedMaps = NavProfile(
            id = "builtin_google_maps",
            packageName = "com.google.android.apps.maps",
            displayName = "Google Maps",
            source = NavProfile.SOURCE_BUILTIN,
        )
        val sample = NavCapturedSample(
            timestampMs = 1700000000000L,
            packageName = "jp.co.toyotaconnected.tlbsapp",
            versionCode = 200L,
            versionName = "4.5.0",
            title = "300m",
            text = "環状七号線",
            subText = null,
            bigText = "300m 環状七号線",
            iconHash = "00ff00ff00ff00ff",
            parsedSummary = "←左折 (TURN/LEFT) 300m 環状七号線",
            source = NavCaptureSource.VISUAL,
            visualTurnType = NavTurnType.TURN.name,
            visualTurnSide = NavTurnSide.LEFT.name,
            matchedBy = "iconHash",
            parsedTurnType = NavTurnType.TURN.name,
            parsedTurnSide = NavTurnSide.LEFT.name,
            parsedDistanceMeters = 300,
            parsedRoadName = "環状七号線",
            bannerBounds = "0.050,0.040,0.450,0.160",
            arrowSplitRatio = 0.21f,
        )
        val excludedSample = sample.copy(packageName = "jp.pioneer.cocchi")

        val json = NavProfileTransfer.buildExportJson(
            exportedAtIso = "2026-12-17T15:00:00.000+0900",
            device = device,
            profiles = listOf(movilink, excludedMaps),
            samples = listOf(sample, excludedSample),
            iconPreviews = mapOf("00ff00ff00ff00ff" to "iVBORw0KGgoAAAANSUhEUg=="),
        )

        val root = NavProfileTransfer.asStringMap(NavProfileTransfer.parseJsonValue(json))!!
        assertEquals(1L, root["schemaVersion"])
        assertEquals("2026-12-17T15:00:00.000+0900", root["exportedAt"])

        val devMap = NavProfileTransfer.asStringMap(root["device"])!!
        assertEquals("Pixel 9", devMap["model"])
        assertEquals(13500L, devMap["aaVersionCode"])

        val excluded = root["excludedPackages"] as List<*>
        assertTrue(excluded.contains("com.google.android.apps.maps"))
        assertTrue(excluded.contains("jp.pioneer.cocchi"))

        val profiles = root["profiles"] as List<*>
        assertEquals(1, profiles.size)
        val exportedProfile = NavProfileTransfer.asStringMap(profiles.first())!!
        assertEquals("jp.co.toyotaconnected.tlbsapp", exportedProfile["packageName"])

        val samples = root["samples"] as List<*>
        assertEquals(1, samples.size)
        val exportedSample = NavProfileTransfer.asStringMap(samples.first())!!
        assertEquals(NavCaptureSource.VISUAL, exportedSample["source"])
        assertEquals("iconHash", exportedSample["matchedBy"])
        assertEquals(300L, exportedSample["parsedDistanceMeters"])
        assertEquals("0.050,0.040,0.450,0.160", exportedSample["bannerBounds"])

        val previews = NavProfileTransfer.asStringMap(root["iconPreviews"])!!
        assertEquals("iVBORw0KGgoAAAANSUhEUg==", previews["00ff00ff00ff00ff"])
    }

    @Test
    fun parseImportJsonSupportsArraySingleObjectAndExportBundle() {
        val arrayJson = """
            [
              {
                "id": "movilink_std",
                "packageName": "jp.co.toyotaconnected.tlbsapp",
                "displayName": "MoviLink",
                "source": "builtin",
                "iconHashMap": {
                  "0011223344556677": {"type": "TURN", "side": "RIGHT"}
                }
              },
              {
                "id": "builtin_google_maps",
                "packageName": "com.google.android.apps.maps",
                "displayName": "Google Maps"
              }
            ]
        """.trimIndent()
        val arrayResult = NavProfileTransfer.parseImportJson(arrayJson)
        assertNull(arrayResult.errorMessage)
        assertEquals(1, arrayResult.importedProfiles.size)
        assertEquals(1, arrayResult.skippedExcludedCount)
        assertEquals(NavProfile.SOURCE_CAPTURED, arrayResult.importedProfiles[0].source)
        assertEquals(
            NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            arrayResult.importedProfiles[0].iconHashMap["0011223344556677"],
        )

        val singleObjJson = """
            {
              "packageName": "jp.co.toyotaconnected.tlbsapp",
              "displayName": "MoviLink Custom",
              "capturedVersionCode": 450,
              "keywordRules": [
                {"keyword": "分岐", "type": "FORK", "side": "LEFT"}
              ]
            }
        """.trimIndent()
        val singleResult = NavProfileTransfer.parseImportJson(singleObjJson)
        assertNull(singleResult.errorMessage)
        assertEquals(1, singleResult.importedProfiles.size)
        assertEquals("imported_jp.co.toyotaconnected.tlbsapp_450", singleResult.importedProfiles[0].id)
        assertEquals(NavTurnType.FORK, singleResult.importedProfiles[0].keywordRules.first().type)

        val bundleJson = """
            {
              "schemaVersion": 1,
              "profiles": [
                {"id": "p_cocchi", "packageName": "jp.pioneer.cocchi"},
                {"id": "p_movi", "packageName": "jp.co.toyotaconnected.tlbsapp", "displayName": "MoviLink"}
              ],
              "samples": []
            }
        """.trimIndent()
        val bundleResult = NavProfileTransfer.parseImportJson(bundleJson)
        assertNull(bundleResult.errorMessage)
        assertEquals(1, bundleResult.importedProfiles.size)
        assertEquals(1, bundleResult.skippedExcludedCount)
        assertEquals("p_movi", bundleResult.importedProfiles[0].id)
    }

    @Test
    fun parseImportJsonFailsSafelyOnMalformedInput() {
        val bad = NavProfileTransfer.parseImportJson("{ not valid json")
        assertTrue(bad.importedProfiles.isEmpty())
        assertNotNull(bad.errorMessage)

        val empty = NavProfileTransfer.parseImportJson("   ")
        assertTrue(empty.importedProfiles.isEmpty())
        assertNotNull(empty.errorMessage)
    }
}
