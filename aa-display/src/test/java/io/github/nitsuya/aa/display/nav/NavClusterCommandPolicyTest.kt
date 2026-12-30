package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class NavClusterCommandPolicyTest {

    private fun sampleGuidance(
        turnType: NavTurnType = NavTurnType.TURN,
        turnSide: NavTurnSide = NavTurnSide.LEFT,
        roadName: String = "",
        distanceMeters: Int = 300,
    ) = NavParsedGuidance(
        packageName = "com.example.nav",
        profileId = "test",
        turnType = turnType,
        turnSide = turnSide,
        roadName = roadName,
        distanceMeters = distanceMeters,
        displayDistanceE3 = distanceMeters * 1000,
        displayDistanceUnit = NavDistanceUnit.METERS,
        timeSeconds = 60,
        matchedBy = "test",
    )

    @Test
    fun resolveTurnNumberUsesUnusedExceptRoundaboutExit() {
        assertEquals(1, NavClusterCommandPolicy.resolveTurnNumber(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT))
        assertEquals(1, NavClusterCommandPolicy.resolveTurnNumber(NavTurnType.ROUNDABOUT_EXIT))
        for (type in NavTurnType.entries) {
            if (type == NavTurnType.ROUNDABOUT_ENTER_AND_EXIT || type == NavTurnType.ROUNDABOUT_EXIT) continue
            assertEquals(-1, NavClusterCommandPolicy.resolveTurnNumber(type))
        }
    }

    @Test
    fun resolveRoadNamePrefersNonBlankRoadAndFallsBackToClusterLabel() {
        assertEquals(
            "国道246号",
            NavClusterCommandPolicy.resolveRoadName(sampleGuidance(roadName = "  国道246号  ")),
        )
        assertEquals(
            "斜め左",
            NavClusterCommandPolicy.resolveRoadName(
                sampleGuidance(
                    turnType = NavTurnType.SLIGHT_TURN,
                    turnSide = NavTurnSide.LEFT,
                    roadName = "   ",
                ),
            ),
        )
        assertEquals(
            "案内中",
            NavClusterCommandPolicy.resolveRoadName(
                sampleGuidance(
                    turnType = NavTurnType.UNKNOWN,
                    turnSide = NavTurnSide.UNSPECIFIED,
                    roadName = "",
                ),
            ),
        )
    }

    @Test
    fun formatTurnClusterLabelProducesConciseJapaneseLabels() {
        assertEquals("直進", formatTurnClusterLabel(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED))
        assertEquals("左折", formatTurnClusterLabel(NavTurnType.TURN, NavTurnSide.LEFT))
        assertEquals("右折", formatTurnClusterLabel(NavTurnType.TURN, NavTurnSide.RIGHT))
        assertEquals("斜め左", formatTurnClusterLabel(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT))
        assertEquals("環状交差点", formatTurnClusterLabel(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.UNSPECIFIED))
        assertEquals("目的地", formatTurnClusterLabel(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED))
        assertEquals("", formatTurnClusterLabel(NavTurnType.UNKNOWN, NavTurnSide.UNSPECIFIED))
    }

    @Test
    fun normalizePollIntervalMsClampsAndUsesDefaultForNonPositive() {
        assertEquals(500L, NavClusterCommandPolicy.normalizePollIntervalMs(0))
        assertEquals(500L, NavClusterCommandPolicy.normalizePollIntervalMs(-10))
        assertEquals(100L, NavClusterCommandPolicy.normalizePollIntervalMs(50))
        assertEquals(250L, NavClusterCommandPolicy.normalizePollIntervalMs(250))
        assertEquals(500L, NavClusterCommandPolicy.normalizePollIntervalMs(500))
        assertEquals(5_000L, NavClusterCommandPolicy.normalizePollIntervalMs(10_000))
    }

    @Test
    fun roadNameStabilizerSuppressesTransientOcrFlickerAndRespectsTransitions() {
        val stabilizer = NavRoadNameStabilizer()

        // 1-2 frame dropped suffix ("鷹野五丁目" -> "鷹野五丁" -> "鷹野五丁目") stays stable
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁目", 800)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 730)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 710)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁目", 660)))

        // 6 consecutive drop frames commits the change
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 590)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 550)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 535)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 530)))
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 525)))
        assertEquals("鷹野五丁", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁", 520)))

        // Longer read upgrades immediately
        assertEquals("鷹野五丁目", stabilizer.stabilize(sampleGuidance(NavTurnType.TURN, NavTurnSide.RIGHT, "鷹野五丁目", 480)))

        // Internal 1-char restoration ("宝町C" -> "宝町IC") upgrades immediately and resists alternating drop flicker
        assertEquals("宝町C", stabilizer.stabilize(sampleGuidance(NavTurnType.OFF_RAMP, NavTurnSide.LEFT, "宝町C", 400)))
        assertEquals("宝町IC", stabilizer.stabilize(sampleGuidance(NavTurnType.OFF_RAMP, NavTurnSide.LEFT, "宝町IC", 380)))
        for (d in listOf(360, 340, 320, 300, 280)) {
            assertEquals("宝町IC", stabilizer.stabilize(sampleGuidance(NavTurnType.OFF_RAMP, NavTurnSide.LEFT, "宝町C", d)))
        }
        assertEquals("宝町IC", stabilizer.stabilize(sampleGuidance(NavTurnType.OFF_RAMP, NavTurnSide.LEFT, "宝町IC", 260)))
        assertEquals("宝町IC", stabilizer.stabilize(sampleGuidance(NavTurnType.OFF_RAMP, NavTurnSide.LEFT, "宝町C", 240)))

        // Transition to unnamed intersection clears immediately
        assertEquals("", stabilizer.stabilize(sampleGuidance(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT, "", 100)))

        // 1-char OCR substitution jitter ("川口JCT" -> "川ロJCT") is suppressed for 1-2 frames
        assertEquals("川口JCT", stabilizer.stabilize(sampleGuidance(NavTurnType.FORK, NavTurnSide.LEFT, "川口JCT", 1100)))
        assertEquals("川口JCT", stabilizer.stabilize(sampleGuidance(NavTurnType.FORK, NavTurnSide.LEFT, "川ロJCT", 980)))
        assertEquals("川口JCT", stabilizer.stabilize(sampleGuidance(NavTurnType.FORK, NavTurnSide.LEFT, "川口JCT", 910)))

        // Distance jump or turn change switches immediately even if similar
        assertEquals("三郷JCT", stabilizer.stabilize(sampleGuidance(NavTurnType.FORK, NavTurnSide.LEFT, "三郷JCT", 3900)))
    }

    @Test
    fun resolveClusterTurnWireAvoidsUnsupportedUnspecifiedSides() {
        val straightCode = NavTurnType.STRAIGHT.aaCode
        val unspecCode = NavTurnSide.UNSPECIFIED.aaCode
        for (type in listOf(
            NavTurnType.FORK,
            NavTurnType.TURN,
            NavTurnType.SLIGHT_TURN,
            NavTurnType.SHARP_TURN,
            NavTurnType.OFF_RAMP,
            NavTurnType.ON_RAMP,
        )) {
            assertEquals(
                ClusterTurnWire(straightCode, unspecCode),
                NavClusterCommandPolicy.resolveClusterTurnWire(type, NavTurnSide.UNSPECIFIED),
            )
        }

        assertEquals(
            ClusterTurnWire(NavTurnType.U_TURN.aaCode, NavTurnSide.RIGHT.aaCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED),
        )
        assertEquals(
            ClusterTurnWire(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT.aaCode, NavTurnSide.LEFT.aaCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.UNSPECIFIED),
        )

        assertEquals(
            ClusterTurnWire(NavTurnType.FORK.aaCode, NavTurnSide.LEFT.aaCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.FORK, NavTurnSide.LEFT),
        )
        assertEquals(
            ClusterTurnWire(NavTurnType.FORK.aaCode, NavTurnSide.RIGHT.aaCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.FORK, NavTurnSide.RIGHT),
        )
        assertEquals(
            ClusterTurnWire(NavTurnType.MERGE.aaCode, unspecCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.MERGE, NavTurnSide.UNSPECIFIED),
        )
        assertEquals(
            ClusterTurnWire(straightCode, unspecCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
        )
        assertEquals(
            ClusterTurnWire(NavTurnType.DESTINATION.aaCode, unspecCode),
            NavClusterCommandPolicy.resolveClusterTurnWire(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED),
        )
    }

    @Test
    fun resolveV2ManeuverTypeCoversAllCombinationsAndExcludesInvalidCodes() {
        for (type in NavTurnType.entries) {
            for (side in NavTurnSide.entries) {
                val code = NavClusterCommandPolicy.resolveV2ManeuverType(type, side)
                val valid = code in 0..29 || code in 32..50
                assertEquals("Invalid maneuver code $code for $type/$side", true, valid)
            }
        }
        assertEquals(0, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.UNKNOWN, NavTurnSide.UNSPECIFIED))
        assertEquals(1, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.DEPART, NavTurnSide.UNSPECIFIED))
        assertEquals(2, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.NAME_CHANGE, NavTurnSide.UNSPECIFIED))
        assertEquals(5, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT))
        assertEquals(6, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT))
        assertEquals(36, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.SLIGHT_TURN, NavTurnSide.UNSPECIFIED))
        assertEquals(7, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.TURN, NavTurnSide.LEFT))
        assertEquals(8, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.TURN, NavTurnSide.RIGHT))
        assertEquals(36, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.TURN, NavTurnSide.UNSPECIFIED))
        assertEquals(9, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.SHARP_TURN, NavTurnSide.LEFT))
        assertEquals(10, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT))
        assertEquals(11, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.U_TURN, NavTurnSide.LEFT))
        assertEquals(12, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.U_TURN, NavTurnSide.RIGHT))
        assertEquals(12, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED))
        assertEquals(15, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ON_RAMP, NavTurnSide.LEFT))
        assertEquals(16, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ON_RAMP, NavTurnSide.RIGHT))
        assertEquals(23, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.OFF_RAMP, NavTurnSide.LEFT))
        assertEquals(24, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.OFF_RAMP, NavTurnSide.RIGHT))
        assertEquals(25, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.FORK, NavTurnSide.LEFT))
        assertEquals(26, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.FORK, NavTurnSide.RIGHT))
        assertEquals(27, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.MERGE, NavTurnSide.LEFT))
        assertEquals(28, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.MERGE, NavTurnSide.RIGHT))
        assertEquals(29, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.MERGE, NavTurnSide.UNSPECIFIED))
        assertEquals(43, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_ENTER, NavTurnSide.LEFT))
        assertEquals(45, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_ENTER, NavTurnSide.RIGHT))
        assertEquals(44, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_EXIT, NavTurnSide.LEFT))
        assertEquals(46, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_EXIT, NavTurnSide.RIGHT))
        assertEquals(32, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.LEFT))
        assertEquals(34, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.RIGHT))
        assertEquals(36, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED))
        assertEquals(41, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.DESTINATION, NavTurnSide.LEFT))
        assertEquals(42, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.DESTINATION, NavTurnSide.RIGHT))
        assertEquals(39, NavClusterCommandPolicy.resolveV2ManeuverType(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED))
    }

    @Test
    fun formatDisplayDistanceHandlesUnitsAndFallbacks() {
        assertEquals("300", NavClusterCommandPolicy.formatDisplayDistance(300_000, 300, NavDistanceUnit.METERS))
        assertEquals("1", NavClusterCommandPolicy.formatDisplayDistance(200, 0, NavDistanceUnit.METERS))
        assertEquals("150", NavClusterCommandPolicy.formatDisplayDistance(150_400, 150, NavDistanceUnit.FEET))
        assertEquals("250", NavClusterCommandPolicy.formatDisplayDistance(249_600, 250, NavDistanceUnit.YARDS))
        assertEquals("1.2", NavClusterCommandPolicy.formatDisplayDistance(1_240, 1_240, NavDistanceUnit.KILOMETERS))
        assertEquals("1.3", NavClusterCommandPolicy.formatDisplayDistance(1_250, 1_250, NavDistanceUnit.KILOMETERS))
        assertEquals("2", NavClusterCommandPolicy.formatDisplayDistance(2_000, 2_000, NavDistanceUnit.KILOMETERS))
        assertEquals("12", NavClusterCommandPolicy.formatDisplayDistance(12_400, 12_400, NavDistanceUnit.KILOMETERS))
        assertEquals("13", NavClusterCommandPolicy.formatDisplayDistance(12_600, 12_600, NavDistanceUnit.KILOMETERS))
        assertEquals("0.5", NavClusterCommandPolicy.formatDisplayDistance(500, 800, NavDistanceUnit.MILES))
        assertEquals("10", NavClusterCommandPolicy.formatDisplayDistance(10_000, 16_093, NavDistanceUnit.MILES))
        assertEquals("450", NavClusterCommandPolicy.formatDisplayDistance(0, 450, NavDistanceUnit.METERS))
        assertEquals("0", NavClusterCommandPolicy.formatDisplayDistance(0, 0, NavDistanceUnit.METERS))
        assertEquals("", NavClusterCommandPolicy.formatDisplayDistance(-1, -1, NavDistanceUnit.METERS))
    }

    @Test
    fun resolveEffectiveClusterProtocolAutoDetectsEmulatorVersionAndRespectsOverride() {
        assertEquals(NavClusterProtocolMode.AUTO, NavClusterProtocolMode.fromConfig(null))
        assertEquals(NavClusterProtocolMode.AUTO, NavClusterProtocolMode.fromConfig("auto"))
        assertEquals(NavClusterProtocolMode.V2, NavClusterProtocolMode.fromConfig("v2"))
        assertEquals(NavClusterProtocolMode.V1, NavClusterProtocolMode.fromConfig("v1"))
        assertEquals(NavClusterProtocolMode.AUTO, NavClusterProtocolMode.fromConfig("invalid"))

        // AUTO: emulator connection or DHU name -> V1
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = true,
                headunitInfo = "Google Desktop Head Unit",
                protocolMajor = 1,
                protocolMinor = 7,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "Google Desktop Head Unit",
                protocolMajor = null,
                protocolMinor = null,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "AA DHU",
                protocolMajor = 1,
                protocolMinor = 6,
            ),
        )

        // AUTO: real head unit protocol version check
        assertEquals(
            NavClusterEffectiveProtocol.V2,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "Honda 3A0",
                protocolMajor = 1,
                protocolMinor = 6,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "Older Headunit",
                protocolMajor = 1,
                protocolMinor = 5,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V2,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "Honda 3A0",
                protocolMajor = null,
                protocolMinor = null,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.AUTO,
                v2BinderAvailable = false,
                isEmulatorConnection = false,
                headunitInfo = "Honda 3A0",
                protocolMajor = 1,
                protocolMinor = 7,
            ),
        )

        // Explicit overrides
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.V1,
                v2BinderAvailable = true,
                isEmulatorConnection = false,
                headunitInfo = "Honda 3A0",
                protocolMajor = 1,
                protocolMinor = 7,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V2,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.V2,
                v2BinderAvailable = true,
                isEmulatorConnection = true,
                headunitInfo = "Google Desktop Head Unit",
                protocolMajor = 1,
                protocolMinor = 5,
            ),
        )
        assertEquals(
            NavClusterEffectiveProtocol.V1,
            NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = NavClusterProtocolMode.V2,
                v2BinderAvailable = false,
                isEmulatorConnection = false,
                headunitInfo = "Honda 3A0",
                protocolMajor = 1,
                protocolMinor = 7,
            ),
        )
    }

    @Test
    fun shouldRelayNotificationToClusterBlocksNonNavAndMediaNotifications() {
        // Non-ongoing notification without profile (e.g., Teams "アクティビティ フィード")
        assertEquals(
            false,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.NOTIFICATION,
                hasProfile = false,
                isOngoing = false,
                distanceMeters = -1,
            ),
        )
        // Non-ongoing notification even with profile
        assertEquals(
            false,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.NOTIFICATION,
                hasProfile = true,
                isOngoing = false,
                distanceMeters = 300,
            ),
        )
        // Ongoing notification without profile and no distance (e.g., YouTube Music "STRAIGHT BET")
        assertEquals(
            false,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.NOTIFICATION,
                hasProfile = false,
                isOngoing = true,
                distanceMeters = -1,
            ),
        )
        // Ongoing notification without profile but with valid distance
        assertEquals(
            true,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.NOTIFICATION,
                hasProfile = false,
                isOngoing = true,
                distanceMeters = 300,
            ),
        )
        // Ongoing notification with known nav profile
        assertEquals(
            true,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.NOTIFICATION,
                hasProfile = true,
                isOngoing = true,
                distanceMeters = -1,
            ),
        )
        // Visual and Accessibility sources are always allowed
        assertEquals(
            true,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.VISUAL,
                hasProfile = false,
                isOngoing = false,
                distanceMeters = -1,
            ),
        )
        assertEquals(
            true,
            NavClusterCommandPolicy.shouldRelayNotificationToCluster(
                captureSource = NavCaptureSource.ACCESSIBILITY,
                hasProfile = false,
                isOngoing = false,
                distanceMeters = -1,
            ),
        )
    }
}
