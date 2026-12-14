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
}
