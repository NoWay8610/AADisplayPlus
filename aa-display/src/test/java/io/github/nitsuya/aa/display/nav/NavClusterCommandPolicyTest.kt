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
}
