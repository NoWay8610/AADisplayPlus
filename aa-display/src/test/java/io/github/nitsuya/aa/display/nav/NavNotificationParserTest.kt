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
            "150 m" to "150 m その先す",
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

        val withPrefixArtifactAndRoad = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "100 m",
                text = null,
                bigText = "100 m その先 Y 川口JCT",
            ),
            profile = null,
        )!!
        assertEquals("川口JCT", withPrefixArtifactAndRoad.roadName)
    }

    @Test
    fun matchesIconHashWithinHammingToleranceAndRejectsAmbiguousTies() {
        assertEquals(0, NavNotificationParser.hammingDistanceHex64("0000000000000000", "0000000000000000"))
        assertEquals(2, NavNotificationParser.hammingDistanceHex64("0000000000000000", "0000000000000003"))
        assertNull(NavNotificationParser.hammingDistanceHex64("short", "0000000000000000"))

        val profile = NavProfile(
            id = "p_near",
            packageName = "jp.co.toyotaconnected.tlbsapp",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_CAPTURED,
            iconHashMap = mapOf(
                "0000000000000000" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            ),
        )

        // Exact match
        val exact = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "200m",
                text = "環状七号線",
                iconHash = "0000000000000000",
            ),
            profile = profile,
        )!!
        assertEquals("iconHash", exact.matchedBy)
        assertEquals(NavTurnType.TURN, exact.turnType)
        assertEquals(NavTurnSide.LEFT, exact.turnSide)

        // Near match (Hamming distance = 3 <= 4)
        val near = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "200m",
                text = "環状七号線",
                iconHash = "0000000000000007",
            ),
            profile = profile,
        )!!
        assertEquals("iconHashNear:3", near.matchedBy)
        assertEquals(NavTurnType.TURN, near.turnType)
        assertEquals(NavTurnSide.LEFT, near.turnSide)

        // Too far (Hamming distance = 5 > 4) falls back to distanceOnly/text/visual
        val far = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "200m",
                text = "環状七号線",
                iconHash = "000000000000001f",
            ),
            profile = profile,
        )!!
        assertEquals("distanceOnly", far.matchedBy)
        assertEquals(NavTurnType.UNKNOWN, far.turnType)

        // Tied distance with conflicting turn specs fails closed
        val tiedMap = mapOf(
            "0000000000000001" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            "0000000000000002" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
        )
        assertNull(NavNotificationParser.matchIconHash("0000000000000000", tiedMap))
    }

    @Test
    fun resolvesRealMovilinkIconHashesEvenWithJctRoadNameOrNearDrift() {
        val movilinkProfile = NavProfile(
            id = "builtin_movilink",
            packageName = "jp.co.toyotaconnected.tlbsapp",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_BUILTIN,
            distanceFields = listOf("title", "text", "bigText", "subText"),
            roadFields = listOf("text", "bigText", "title", "subText"),
            turnFields = listOf("title", "text", "bigText", "subText"),
            keywordRules = listOf(
                NavKeywordRule("IC入口", NavTurnType.ON_RAMP, NavTurnSide.UNSPECIFIED),
                NavKeywordRule("IC出口", NavTurnType.OFF_RAMP, NavTurnSide.UNSPECIFIED),
                NavKeywordRule("JCT", NavTurnType.FORK, NavTurnSide.UNSPECIFIED),
            ),
            iconHashMap = mapOf(
                "2020202020200020" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
                "0404040408200080" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
                "0000000080420804" to NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
            ),
        )

        for (straightHash in listOf("2020202020200020", "2020202020208020", "2020202020200040")) {
            val parsed = NavNotificationParser.parse(
                snapshot(
                    pkg = "jp.co.toyotaconnected.tlbsapp",
                    title = "20 km",
                    text = "久喜白岡JCT",
                    bigText = "20 km 久喜白岡JCT",
                    iconHash = straightHash,
                ),
                profile = movilinkProfile,
            )!!
            assertEquals("Hash $straightHash should resolve to STRAIGHT", NavTurnType.STRAIGHT, parsed.turnType)
            assertEquals(NavTurnSide.UNSPECIFIED, parsed.turnSide)
            assertEquals("久喜白岡JCT", parsed.roadName)
        }

        val slightRight = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "60 m",
                text = null,
                bigText = "60 m その先1",
                iconHash = "0404040408200080",
            ),
            profile = movilinkProfile,
        )!!
        assertEquals(NavTurnType.SLIGHT_TURN, slightRight.turnType)
        assertEquals(NavTurnSide.RIGHT, slightRight.turnSide)
        assertEquals("iconHash", slightRight.matchedBy)

        val forkLeft = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "100 m",
                text = "川口JCT",
                bigText = "100 m その先 Y 川口JCT",
                iconHash = "0000000080420804",
            ),
            profile = movilinkProfile,
        )!!
        assertEquals(NavTurnType.FORK, forkLeft.turnType)
        assertEquals(NavTurnSide.LEFT, forkLeft.turnSide)
        assertEquals("iconHash", forkLeft.matchedBy)
        assertEquals("川口JCT", forkLeft.roadName)
    }

    @Test
    fun normalizesOcrDistanceZeroAndMissingIcCharacter() {
        val distOm = NavNotificationParser.parseDistance("Om")!!
        assertEquals(0, distOm.distanceMeters)
        assertEquals(NavDistanceUnit.METERS, distOm.unit)

        val dist1O0 = NavNotificationParser.parseDistance("1O0 m")!!
        assertEquals(100, dist1O0.distanceMeters)

        assertEquals("0m" to null, NavVisualBannerDetector.cleanBannerOcrText("Om"))
        assertEquals("0 m" to "台場", NavVisualBannerDetector.cleanBannerOcrText("O m 台場"))
        assertEquals("150 m" to "宝町IC", NavVisualBannerDetector.cleanBannerOcrText("150 m\n宝町C"))

        val omParsed = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "Om",
                text = null,
                bigText = "Om",
            ),
            profile = null,
        )!!
        assertEquals(0, omParsed.distanceMeters)
        assertEquals("", omParsed.roadName)

        val omWithRoad = NavNotificationParser.parse(
            snapshot(
                pkg = "jp.co.toyotaconnected.tlbsapp",
                title = "O m 台場",
                text = null,
                bigText = "O m 台場",
            ),
            profile = null,
        )!!
        assertEquals(0, omWithRoad.distanceMeters)
        assertEquals("台場", omWithRoad.roadName)

        val icCases = listOf(
            "100 m 宝町C" to "宝町IC",
            "200 m 宝町|C" to "宝町IC",
            "300 m 台場C出口" to "台場IC出口",
            "100 m 川口JCT" to "川口JCT",
        )
        for ((bigText, expectedRoad) in icCases) {
            val parsed = NavNotificationParser.parse(
                snapshot(
                    pkg = "jp.co.toyotaconnected.tlbsapp",
                    title = "100 m",
                    text = null,
                    bigText = bigText,
                ),
                profile = null,
            )!!
            assertEquals("Road mismatch for $bigText", expectedRoad, parsed.roadName)
        }
    }

    @Test
    fun allExpandedMovilinkHashesResolveUnambiguously() {
        val iconMap = mapOf(
            "2020202020200020" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            "4040404040400020" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            "0000000000028002" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            "0202020202820080" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            "0101010101818040" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            "0000000080200808" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT),
            "0404040408200080" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
            "0202020208200000" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
            "0000000080420804" to NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
            "0000008080200804" to NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
            "0000004010084010" to NavTurnSpec(NavTurnType.MERGE, NavTurnSide.LEFT),
            "0000004010104008" to NavTurnSpec(NavTurnType.MERGE, NavTurnSide.LEFT),
        )
        for ((hash, expected) in iconMap) {
            val matched = NavNotificationParser.matchIconHash(hash, iconMap)
            assertNotNull("Hash $hash failed to match cleanly", matched)
            assertEquals(expected, matched!!.first)
            assertEquals(0, matched.second)
        }
    }

    @Test
    fun parsesYahooCarNaviDiagonalPhrasingAndVisualTopBannerCases() {
        assertEquals(
            NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
            NavNotificationParser.parseTurnFromText("右斜め方向"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT),
            NavNotificationParser.parseTurnFromText("左斜め方向"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT),
            NavNotificationParser.parseTurnFromText("右斜め後方"),
        )
        assertEquals(
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.LEFT),
            NavNotificationParser.parseTurnFromText("左斜め後方"),
        )

        // Highway green banner: straight arrow toward Hamazakibashi JCT
        val jctSnap = NavNotificationSnapshot(
            packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
            appVersionCode = 485L,
            appVersionName = "6.51.0",
            notificationKey = "vis:${NavVisualBannerDetector.PKG_YAHOO_CARNAVI}",
            title = "2.5km",
            text = "浜崎橋JCT",
            subText = null,
            bigText = "2.5km・浜崎橋JCT",
            isOngoing = true,
            iconHash = "2020202020202020",
            hasIcon = true,
            postedAtMs = 1_000L,
            visualTurnHint = NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            captureSource = NavCaptureSource.VISUAL,
        )
        val jctParsed = NavNotificationParser.parse(jctSnap, null)!!
        assertEquals(NavTurnType.STRAIGHT, jctParsed.turnType)
        assertEquals(NavTurnSide.UNSPECIFIED, jctParsed.turnSide)
        assertEquals(2500, jctParsed.distanceMeters)
        assertEquals("浜崎橋JCT", jctParsed.roadName)

        // Local blue banner: "100m・左折" must not set roadName to bare "左折"
        val localSnap = NavNotificationSnapshot(
            packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
            appVersionCode = 485L,
            appVersionName = "6.51.0",
            notificationKey = "vis:${NavVisualBannerDetector.PKG_YAHOO_CARNAVI}",
            title = "100m",
            text = "左折",
            subText = null,
            bigText = "100m・左折",
            isOngoing = true,
            iconHash = "0000000000028002",
            hasIcon = true,
            postedAtMs = 2_000L,
            visualTurnHint = NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            captureSource = NavCaptureSource.VISUAL,
        )
        val localParsed = NavNotificationParser.parse(localSnap, null)!!
        assertEquals(NavTurnType.TURN, localParsed.turnType)
        assertEquals(NavTurnSide.LEFT, localParsed.turnSide)
        assertEquals(100, localParsed.distanceMeters)
        assertEquals("", localParsed.roadName)

        // Accessibility snapshot must not leak bigText debug node dump into roadName
        val accSnap = NavNotificationSnapshot(
            packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
            appVersionCode = 485L,
            appVersionName = "6.51.0",
            notificationKey = "vd:${NavVisualBannerDetector.PKG_YAHOO_CARNAVI}",
            title = "410m 右斜め方向",
            text = null,
            subText = null,
            bigText = "node: 410\nnode: 右斜め方向\nnode: m\ncross_name: 5.6km\ncontroller_vics: 20:00",
            isOngoing = true,
            iconHash = null,
            hasIcon = false,
            postedAtMs = 3_000L,
            captureSource = NavCaptureSource.ACCESSIBILITY,
        )
        val accParsed = NavNotificationParser.parse(accSnap, null)!!
        assertEquals(NavTurnType.SLIGHT_TURN, accParsed.turnType)
        assertEquals(NavTurnSide.RIGHT, accParsed.turnSide)
        assertEquals(410, accParsed.distanceMeters)
        assertEquals("", accParsed.roadName)
    }

    @Test
    fun stripsLatinMiddleDotAndResolvesYahooVerifiedIconHashes() {
        val bareLeft = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "·左折",
                text = null,
                bigText = "·左折",
            ),
            profile = null,
        )!!
        assertEquals(NavTurnType.TURN, bareLeft.turnType)
        assertEquals(NavTurnSide.LEFT, bareLeft.turnSide)
        assertEquals("", bareLeft.roadName)

        val harumi = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "720m",
                text = "· 晴海大橋南詰",
                bigText = "720m· 晴海大橋南詰",
            ),
            profile = null,
        )!!
        assertEquals(720, harumi.distanceMeters)
        assertEquals("晴海大橋南詰", harumi.roadName)

        val yahooMap = mapOf(
            "1010101010004010" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            "1020202020200000" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            "0020808080800000" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
            "0000000808800808" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            "0000000008800808" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            "0000001008800810" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
            "0202028204000040" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            "0000000042220840" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT),
            "0202020410200000" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
            "0000202020120810" to NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
        )
        for ((hash, expected) in yahooMap) {
            val matched = NavNotificationParser.matchIconHash(hash, yahooMap)
            assertNotNull("Yahoo hash $hash failed to match unambiguously", matched)
            assertEquals(expected, matched!!.first)
            assertEquals(0, matched.second)
        }
    }

    @Test
    fun fixesYahooCommaLeftExitPrefixDuplicateIcAndRightTurnEntry() {
        // 1. "10m,左折" fallback to bigText must not leak ",左折" as roadName
        val commaLeft = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "10m",
                text = "左折",
                bigText = "10m,左折",
            ),
            profile = null,
        )!!
        assertEquals(10, commaLeft.distanceMeters)
        assertEquals(NavTurnType.TURN, commaLeft.turnType)
        assertEquals(NavTurnSide.LEFT, commaLeft.turnSide)
        assertEquals("", commaLeft.roadName)

        // 2. Leading "出口" with OCR punctuation "。" -> roadName "台場IC" and OFF_RAMP preserved
        val exitDaiba = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "1.2km",
                text = "出口 台場IC",
                bigText = "出口 1.2km。台場IC",
            ),
            profile = null,
        )!!
        assertEquals(1200, exitDaiba.distanceMeters)
        assertEquals(NavTurnType.OFF_RAMP, exitDaiba.turnType)
        assertEquals("台場IC", exitDaiba.roadName)

        val exitRawPunct = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "1.2km",
                text = "出口 。台場IC",
                bigText = "出口 1.2km。台場IC",
            ),
            profile = null,
        )!!
        assertEquals(NavTurnType.OFF_RAMP, exitRawPunct.turnType)
        assertEquals("台場IC", exitRawPunct.roadName)

        // 3. Standalone "出口" must not become roadName
        val bareExit = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "500m",
                text = "出口",
                bigText = "出口 500m",
            ),
            profile = null,
        )!!
        assertEquals(500, bareExit.distanceMeters)
        assertEquals(NavTurnType.OFF_RAMP, bareExit.turnType)
        assertEquals("", bareExit.roadName)

        // 4. Duplicate I-like OCR artifact before IC
        assertEquals("台場IC", NavNotificationParser.normalizeOcrArtifacts("台場1IC"))
        assertEquals("台場IC", NavNotificationParser.normalizeOcrArtifacts("台場|IC"))
        assertEquals("台場IC", NavNotificationParser.normalizeOcrArtifacts("台場lIC"))
        assertEquals(
            "1.2km" to "出口 台場IC",
            NavVisualBannerDetector.cleanBannerOcrText("出口 1.2km。台場1IC"),
        )

        // 5. Verified Yahoo 90° right-turn hash overrides "入口" text rule
        val yahooProfile = NavProfile(
            id = "builtin_yahoo_carnavi",
            packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
            displayName = "Yahoo!カーナビ",
            source = NavProfile.SOURCE_BUILTIN,
            distanceFields = listOf("title", "text", "bigText", "subText"),
            roadFields = listOf("text", "title", "bigText", "subText"),
            turnFields = listOf("title", "text", "bigText", "subText"),
            iconHashMap = mapOf(
                "0202028204000040" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            ),
        )
        val rightEntry = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "100m",
                text = "海浜公園入口",
                bigText = "100m·海浜公園入口",
                iconHash = "0202028204000040",
            ),
            profile = yahooProfile,
        )!!
        assertEquals(NavTurnType.TURN, rightEntry.turnType)
        assertEquals(NavTurnSide.RIGHT, rightEntry.turnSide)
        assertEquals("iconHash", rightEntry.matchedBy)
        assertEquals("海浜公園入口", rightEntry.roadName)
    }

    @Test
    fun fixesJctMisreadSkipYahooBigTextAndResolvesNewYahooHashes() {
        // 1. OCR JCT artifact normalization
        assertEquals("浜崎橋JCT", NavNotificationParser.normalizeOcrArtifacts("浜崎橋┘CT"))
        assertEquals("有明JCT", NavNotificationParser.normalizeOcrArtifacts("有明」CT"))
        assertEquals("東雲JCT", NavNotificationParser.normalizeOcrArtifacts("東雲]CT"))

        val jctParsed = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "900m",
                text = "浜崎橋┘CT",
                bigText = "900m·浜崎橋┘CT",
            ),
            profile = null,
        )!!
        assertEquals("浜崎橋JCT", jctParsed.roadName)
        assertEquals(NavTurnType.FORK, jctParsed.turnType)

        // 2. Yahoo VISUAL snapshot must not fall back to raw bigText and leak "間"
        val noBigTextLeak = NavNotificationParser.parse(
            NavNotificationSnapshot(
                packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                appVersionCode = 1L,
                appVersionName = "1.0",
                notificationKey = "vis:${NavVisualBannerDetector.PKG_YAHOO_CARNAVI}",
                title = "2.1km",
                text = null,
                subText = null,
                bigText = "間2.1km",
                isOngoing = true,
                iconHash = null,
                hasIcon = false,
                postedAtMs = 1L,
                captureSource = NavCaptureSource.VISUAL,
            ),
            profile = null,
        )!!
        assertEquals(2100, noBigTextLeak.distanceMeters)
        assertEquals("", noBigTextLeak.roadName)

        // 3. Verified Yahoo hashes from 231805 export
        val yahooProfile = NavProfile(
            id = "builtin_yahoo_carnavi",
            packageName = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
            displayName = "Yahoo!カーナビ",
            source = NavProfile.SOURCE_BUILTIN,
            iconHashMap = mapOf(
                "2020202020008020" to NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
                "0000008041120820" to NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
                "0102428202422210" to NavTurnSpec(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED),
            ),
        )

        val uTurn = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "300m",
                text = "Uターン",
                bigText = "300m·Uターン",
                iconHash = "0102428202422210",
            ),
            profile = yahooProfile,
        )!!
        assertEquals(NavTurnType.U_TURN, uTurn.turnType)
        assertEquals("iconHash", uTurn.matchedBy)

        val forkOoi = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "2.1km",
                text = "大井IC",
                bigText = "間2.1km·大井IC",
                iconHash = "0000008041120820",
            ),
            profile = yahooProfile,
        )!!
        assertEquals(NavTurnType.FORK, forkOoi.turnType)
        assertEquals(NavTurnSide.LEFT, forkOoi.turnSide)
        assertEquals("iconHash", forkOoi.matchedBy)
        assertEquals("大井IC", forkOoi.roadName)

        val straightAriake = NavNotificationParser.parse(
            snapshot(
                pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                title = "300m",
                text = "有明JCT",
                bigText = "300m·有明JCT",
                iconHash = "2020202020008020",
            ),
            profile = yahooProfile,
        )!!
        assertEquals(NavTurnType.STRAIGHT, straightAriake.turnType)
        assertEquals("iconHash", straightAriake.matchedBy)
    }

    @Test
    fun normalizesCjkSandwichedColonAndMatchesExactYahooSlightRightHash() {
        assertEquals("日本橋北詰", NavNotificationParser.normalizeOcrArtifacts("日本橋:北詰"))
        assertEquals("日本橋北詰", NavNotificationParser.normalizeOcrArtifacts("日本橋：北詰"))
        assertEquals("日本橋北詰", NavNotificationParser.normalizeOcrArtifacts("日本橋;北詰"))
        assertEquals("20:39着", NavNotificationParser.normalizeOcrArtifacts("20:39着"))

        val yahooMap = mapOf(
            "0202020410200000" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
            "0202020810400000" to NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
        )
        val matched = NavNotificationParser.matchIconHash("0202020810400000", yahooMap)
        assertNotNull(matched)
        assertEquals(NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT), matched!!.first)
        assertEquals(0, matched.second)
    }
}
