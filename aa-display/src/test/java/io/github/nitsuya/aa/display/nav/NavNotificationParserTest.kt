package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavNotificationParserTest {

    private fun snapshot(
        pkg: String = "com.google.android.apps.maps",
        title: String? = null,
        text: String? = null,
        subText: String? = null,
        bigText: String? = null,
        isOngoing: Boolean = true,
        iconHash: String? = null,
    ) = NavNotificationSnapshot(
        packageName = pkg,
        appVersionCode = 1000L,
        appVersionName = "1.0",
        notificationKey = "key1",
        title = title,
        text = text,
        subText = subText,
        bigText = bigText,
        isOngoing = isOngoing,
        iconHash = iconHash,
        hasIcon = iconHash != null,
        postedAtMs = 1_000L,
    )

    @Test
    fun parsesDistanceUnitsIncludingFullWidthAndAvoidsMinutesCollision() {
        val m = NavNotificationParser.parseDistance("300m 左折")!!
        assertEquals(300, m.distanceMeters)
        assertEquals(300_000, m.displayDistanceE3)
        assertEquals(NavDistanceUnit.METERS, m.unit)

        val km = NavNotificationParser.parseDistance("1.2 km先 右折")!!
        assertEquals(1200, km.distanceMeters)
        assertEquals(1200, km.displayDistanceE3)
        assertEquals(NavDistanceUnit.KILOMETERS, km.unit)

        val fullWidth = NavNotificationParser.parseDistance("５００ｍ")!!
        assertEquals(500, fullWidth.distanceMeters)
        assertEquals(NavDistanceUnit.METERS, fullWidth.unit)

        val mi = NavNotificationParser.parseDistance("0.5 mi")!!
        assertEquals(805, mi.distanceMeters)
        assertEquals(500, mi.displayDistanceE3)
        assertEquals(NavDistanceUnit.MILES, mi.unit)

        assertNull(NavNotificationParser.parseDistance("15 min remaining"))
    }

    @Test
    fun parsesRemainingTimeInJapaneseAndEnglish() {
        assertEquals(900, NavNotificationParser.parseRemainingTimeSeconds("残り15分 (5.2km)"))
        assertEquals(4800, NavNotificationParser.parseRemainingTimeSeconds("1時間20分"))
        assertEquals(1500, NavNotificationParser.parseRemainingTimeSeconds("25 min"))
        assertEquals(3900, NavNotificationParser.parseRemainingTimeSeconds("1 hr 5 min"))
        assertEquals(-1, NavNotificationParser.parseRemainingTimeSeconds("右折 環状七号線"))
    }

    @Test
    fun parsesJapaneseAndEnglishNavigationNotifications() {
        val mapsGuidance = NavNotificationParser.parse(
            snapshot = snapshot(
                pkg = "com.google.android.apps.maps",
                title = "350 m · 左折",
                text = "明治通り",
                subText = "12分 (4.5km)",
            ),
            profile = null,
        )!!
        assertEquals(NavTurnType.TURN, mapsGuidance.turnType)
        assertEquals(NavTurnSide.LEFT, mapsGuidance.turnSide)
        assertEquals(350, mapsGuidance.distanceMeters)
        assertEquals(720, mapsGuidance.timeSeconds)
        assertEquals("明治通り", mapsGuidance.roadName)

        val movilinkGuidance = NavNotificationParser.parse(
            snapshot = snapshot(
                pkg = "jp.co.toyota.movilink",
                title = "1.5キロ 斜め右",
                text = "国道246号",
                subText = "到着予定 1時間10分",
            ),
            profile = null,
        )!!
        assertEquals(NavTurnType.SLIGHT_TURN, movilinkGuidance.turnType)
        assertEquals(NavTurnSide.RIGHT, movilinkGuidance.turnSide)
        assertEquals(1500, movilinkGuidance.distanceMeters)
        assertEquals(4200, movilinkGuidance.timeSeconds)
        assertEquals("国道246号", movilinkGuidance.roadName)
    }

    @Test
    fun prefersProfileIconHashOverTextKeywords() {
        val profile = NavProfile(
            id = "p1",
            packageName = "jp.co.toyota.movilink",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_CAPTURED,
            iconHashMap = mapOf(
                "0123456789abcdef" to NavTurnSpec(NavTurnType.ROUNDABOUT_EXIT, NavTurnSide.LEFT),
            ),
        )
        val guidance = NavNotificationParser.parse(
            snapshot = snapshot(
                pkg = "jp.co.toyota.movilink",
                title = "200m",
                text = "豊洲駅",
                iconHash = "0123456789abcdef",
            ),
            profile = profile,
        )!!
        assertEquals(NavTurnType.ROUNDABOUT_EXIT, guidance.turnType)
        assertEquals(NavTurnSide.LEFT, guidance.turnSide)
        assertEquals("iconHash", guidance.matchedBy)
    }

    @Test
    fun ignoresNonNavigationNotification() {
        val s = snapshot(
            pkg = "com.example.chat",
            title = "田中",
            text = "あとで電話します",
            isOngoing = false,
        )
        assertNull(NavNotificationParser.parse(s, null))
        assertFalse(NavNotificationParser.looksLikeNavigationNotification(s))
    }

    @Test
    fun generatesAutoProfileFromCapturedSamples() {
        val samples = listOf(
            NavCapturedSample(
                timestampMs = 1L,
                packageName = "jp.co.toyota.movilink",
                versionCode = 202501L,
                versionName = "3.4.0",
                title = "400m 右折",
                text = "新大橋通り",
                subText = "20分",
                bigText = null,
                iconHash = "aaaa",
                parsedSummary = null,
            ),
            NavCapturedSample(
                timestampMs = 2L,
                packageName = "jp.co.toyota.movilink",
                versionCode = 202501L,
                versionName = "3.4.0",
                title = "1.2km 左方向へ分岐",
                text = "首都高速都心環状線",
                subText = "18分",
                bigText = null,
                iconHash = "bbbb",
                parsedSummary = null,
            ),
        )
        val generated = NavNotificationParser.generateAutoProfile(
            packageName = "jp.co.toyota.movilink",
            displayName = "MoviLink",
            versionCode = 202501L,
            versionName = "3.4.0",
            samples = samples,
        )
        assertEquals(NavProfile.SOURCE_CAPTURED, generated.source)
        assertEquals(202501L, generated.minVersionCode)
        assertEquals("3.4.0", generated.capturedVersionName)
        assertEquals("title", generated.distanceFields.first())
        assertEquals("title", generated.turnFields.first())
        assertNotNull(NavProfileMatcher.selectProfile(listOf(generated), "jp.co.toyota.movilink", 202501L, "3.4.0"))
        assertTrue(generated.enabled)
    }

    @Test
    fun formatsReadableTurnDebugLabels() {
        assertEquals("↑直進", formatTurnDebugLabel(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED))
        assertEquals("←左折", formatTurnDebugLabel(NavTurnType.TURN, NavTurnSide.LEFT))
        assertEquals("→右折", formatTurnDebugLabel(NavTurnType.TURN, NavTurnSide.RIGHT))
        assertEquals("↖斜め左", formatTurnDebugLabel(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT))
        assertEquals("↗斜め右", formatTurnDebugLabel(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT))
        assertEquals("↩Uターン", formatTurnDebugLabel(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED))
        assertEquals("↖左分岐", formatTurnDebugLabel(NavTurnType.FORK, NavTurnSide.LEFT))
        assertEquals("★到着", formatTurnDebugLabel(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED))
        assertEquals("?不明", formatTurnDebugLabel(NavTurnType.UNKNOWN, NavTurnSide.UNSPECIFIED))
    }

    @Test
    fun parsesSharpTurnBackAndForkDirectionsInJapanese() {
        assertEquals(
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.LEFT),
            NavNotificationParser.parseTurnFromText("200m先 斜め左後ろ"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT),
            NavNotificationParser.parseTurnFromText("300m先 斜め右後ろ"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
            NavNotificationParser.parseTurnFromText("JCTを左方向"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.FORK, NavTurnSide.RIGHT),
            NavNotificationParser.parseTurnFromText("右方向へ分岐"),
        )
    }

    @Test
    fun mergesVisualArrowSideIntoUnspecifiedKeywordRuleMatch() {
        val movilinkLikeProfile = NavProfile(
            id = "builtin_movilink",
            packageName = "jp.co.toyotaconnected.tlbsapp",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_BUILTIN,
            keywordRules = listOf(
                NavKeywordRule("JCT", NavTurnType.FORK, NavTurnSide.UNSPECIFIED),
            ),
        )
        val snap = NavNotificationSnapshot(
            packageName = "jp.co.toyotaconnected.tlbsapp",
            appVersionCode = 490L,
            appVersionName = "4.1.0",
            notificationKey = "vis:jp.co.toyotaconnected.tlbsapp",
            title = "11 km",
            text = "川口JCT",
            subText = null,
            bigText = "11 km その先 川口JCT",
            isOngoing = true,
            iconHash = "0123456789abcdef",
            hasIcon = true,
            postedAtMs = 1_000L,
            visualTurnHint = NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT),
        )
        val parsed = NavNotificationParser.parse(snap, movilinkLikeProfile)!!
        assertEquals(NavTurnType.FORK, parsed.turnType)
        assertEquals(NavTurnSide.LEFT, parsed.turnSide)
        assertEquals("川口JCT", parsed.roadName)
    }

    @Test
    fun stripsSonosakiOcrArtifactsWithoutLeavingUnnamedRoadRemnants() {
        val cases = listOf(
            "110m" to "110m その先T",
            "30 m" to "30 m その先1",
            "50 m" to "50 m その先|",
        )
        for ((title, bigText) in cases) {
            val parsed = NavNotificationParser.parse(
                snapshot(
                    pkg = "jp.co.toyotaconnected.tlbsapp",
                    title = title,
                    text = null,
                    bigText = bigText,
                ),
                profile = null,
            )!!
            assertEquals("Expected empty roadName for $bigText", "", parsed.roadName)
        }

        val withRoad = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "90 m",
                text = null,
                bigText = "90 m 川口JCT その先Y",
            ),
            profile = null,
        )!!
        assertEquals("川口JCT", withRoad.roadName)
    }
}
