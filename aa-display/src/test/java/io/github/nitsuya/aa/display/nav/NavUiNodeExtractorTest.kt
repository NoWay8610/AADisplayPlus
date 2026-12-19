package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavUiNodeExtractorTest {

    @Test
    fun extractsMoviLinkLikeBannerNodesWithContentDescriptionArrow() {
        val nodes = listOf(
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/turn_icon",
                text = null,
                contentDescription = "左折",
                top = 40,
                bottom = 140,
                left = 20,
                right = 120,
            ),
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/distance_text",
                text = "300m",
                contentDescription = null,
                top = 50,
                bottom = 120,
                left = 140,
                right = 300,
            ),
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/road_name_text",
                text = "環状七号線",
                contentDescription = null,
                top = 150,
                bottom = 220,
                left = 140,
                right = 500,
            ),
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/eta_remaining",
                text = "残り 24分",
                contentDescription = null,
                top = 920,
                bottom = 980,
                left = 40,
                right = 240,
            ),
        )

        val snapshot = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.toyota.movilink",
            versionCode = 202501L,
            versionName = "3.4.0",
            displayHeight = 1080,
            nodes = nodes,
            postedAtMs = 1234L,
        )!!

        assertEquals("vd:jp.co.toyota.movilink", snapshot.notificationKey)
        assertTrue(snapshot.bigText?.contains("turn_icon: 左折") == true)

        val guidance = NavNotificationParser.parse(snapshot, null)!!
        assertEquals(NavTurnType.TURN, guidance.turnType)
        assertEquals(NavTurnSide.LEFT, guidance.turnSide)
        assertEquals(300, guidance.distanceMeters)
        assertEquals("環状七号線", guidance.roadName)
        assertEquals(1440, guidance.timeSeconds)
    }

    @Test
    fun extractsYahooCarNaviLikeCombinedBannerText() {
        val nodes = listOf(
            UiTextNode(
                viewId = "jp.co.yahoo.android.apps.navi:id/banner_main",
                text = "1.2km 先 斜め右",
                contentDescription = null,
                top = 40,
                bottom = 120,
                left = 20,
                right = 400,
            ),
            UiTextNode(
                viewId = "jp.co.yahoo.android.apps.navi:id/next_street",
                text = "明治通り",
                contentDescription = null,
                top = 130,
                bottom = 190,
                left = 20,
                right = 400,
            ),
        )

        val snapshot = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.yahoo.android.apps.navi",
            versionCode = 100L,
            versionName = "4.0.0",
            displayHeight = 1080,
            nodes = nodes,
            postedAtMs = 5678L,
        )!!

        val guidance = NavNotificationParser.parse(snapshot, null)!!
        assertEquals(NavTurnType.SLIGHT_TURN, guidance.turnType)
        assertEquals(NavTurnSide.RIGHT, guidance.turnSide)
        assertEquals(1200, guidance.distanceMeters)
        assertEquals("明治通り", guidance.roadName)
    }

    @Test
    fun ignoresNonGuidanceMapIdleScreen() {
        val nodes = listOf(
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/search_box",
                text = "目的地を検索",
                contentDescription = null,
                top = 40,
                bottom = 120,
                left = 20,
                right = 600,
            ),
            UiTextNode(
                viewId = "jp.co.toyota.movilink:id/zoom_in",
                text = null,
                contentDescription = "拡大",
                top = 600,
                bottom = 680,
                left = 1700,
                right = 1800,
            ),
        )

        val snapshot = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.toyota.movilink",
            versionCode = 202501L,
            versionName = "3.4.0",
            displayHeight = 1080,
            nodes = nodes,
            postedAtMs = 9999L,
        )
        assertNotNull(snapshot)
        assertNull(NavNotificationParser.parse(snapshot!!, null))
    }

    @Test
    fun combinesYahooCarNaviSplitDistanceNodesAndIgnoresSkewerAndZoomText() {
        val nodes = listOf(
            UiTextNode(viewId = null, text = "410", contentDescription = null, top = 40, bottom = 110, left = 120, right = 220),
            UiTextNode(viewId = null, text = null, contentDescription = "右斜め方向", top = 40, bottom = 120, left = 20, right = 100),
            UiTextNode(viewId = null, text = "m", contentDescription = null, top = 70, bottom = 110, left = 225, right = 260),
            UiTextNode(viewId = null, text = "・", contentDescription = null, top = 60, bottom = 100, left = 265, right = 280),
            UiTextNode(viewId = "jp.co.yahoo.android.apps.navi:id/cross_name", text = "5.6km", contentDescription = null, top = 160, bottom = 200, left = 1500, right = 1650),
            UiTextNode(viewId = "jp.co.yahoo.android.apps.navi:id/controller_vics", text = "20:00", contentDescription = null, top = 210, bottom = 250, left = 1400, right = 1500),
            UiTextNode(viewId = "jp.co.yahoo.android.apps.navi:id/navigation_highway_view_skewer", text = null, contentDescription = "Skewer", top = 260, bottom = 600, left = 1500, right = 1700),
            UiTextNode(viewId = "jp.co.yahoo.android.apps.navi:id/zoom_text", text = "60m", contentDescription = null, top = 800, bottom = 840, left = 1400, right = 1500),
        )

        val snapshot = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.yahoo.android.apps.navi",
            versionCode = 485L,
            versionName = "6.51.0",
            displayHeight = 1080,
            nodes = nodes,
            postedAtMs = 10_000L,
        )!!

        assertEquals("410m 右斜め方向", snapshot.title)
        assertNull(snapshot.text)

        val guidance = NavNotificationParser.parse(snapshot, null)!!
        assertEquals(NavTurnType.SLIGHT_TURN, guidance.turnType)
        assertEquals(NavTurnSide.RIGHT, guidance.turnSide)
        assertEquals(410, guidance.distanceMeters)
        assertEquals("", guidance.roadName)
    }

    @Test
    fun combinesSplitDistanceNodesProportionallyAcrossScreenHeights() {
        // Tall display (2400px): vertical offset 200px (~8.3% of height, > old 120px cap) must still combine
        val tallNodes = listOf(
            UiTextNode(viewId = null, text = "2.5", contentDescription = null, top = 80, bottom = 200, left = 200, right = 400),
            UiTextNode(viewId = null, text = "km", contentDescription = null, top = 280, bottom = 360, left = 410, right = 500),
            UiTextNode(viewId = null, text = null, contentDescription = "直進", top = 80, bottom = 240, left = 40, right = 180),
        )
        val tallSnap = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.yahoo.android.apps.navi",
            versionCode = 485L,
            versionName = "6.51.0",
            displayHeight = 2400,
            nodes = tallNodes,
            postedAtMs = 1L,
        )!!
        assertEquals("2.5km 直進", tallSnap.title)

        // Compact display (480px): distant unit node at top=200 (delta=180px = 37.5%) must NOT combine with num at top=20
        val compactNodes = listOf(
            UiTextNode(viewId = null, text = "300", contentDescription = null, top = 20, bottom = 50, left = 50, right = 100),
            UiTextNode(viewId = null, text = "m", contentDescription = null, top = 200, bottom = 225, left = 50, right = 70),
            UiTextNode(viewId = "jp.co.yahoo.android.apps.navi:id/banner", text = "1.2km 左折", contentDescription = null, top = 20, bottom = 55, left = 120, right = 300),
        )
        val compactSnap = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = "jp.co.yahoo.android.apps.navi",
            versionCode = 485L,
            versionName = "6.51.0",
            displayHeight = 480,
            nodes = compactNodes,
            postedAtMs = 2L,
        )!!
        val compactParsed = NavNotificationParser.parse(compactSnap, null)!!
        assertEquals(1200, compactParsed.distanceMeters)
        assertEquals(NavTurnType.TURN, compactParsed.turnType)
        assertEquals(NavTurnSide.LEFT, compactParsed.turnSide)
    }
}
