package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMicSearchPolicyTest {

    @Test
    fun `specForPackage returns expected step count for built-in nav apps`() {
        val movilink = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_MOVILINK)
        assertEquals(1, movilink.steps.size)
        assertEquals("mic_button", movilink.steps.first().name)

        val navitime = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_CARNAVITIME)
        assertEquals(1, navitime.steps.size)
        assertEquals("mic_button", navitime.steps.first().name)

        val yahoo = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI)
        assertEquals(2, yahoo.steps.size)
        assertEquals("search_button", yahoo.steps[0].name)
        assertEquals("mic_button", yahoo.steps[1].name)

        val generic = VoiceMicSearchPolicy.specForPackage("com.example.other")
        assertEquals(1, generic.steps.size)
        assertEquals("*", generic.packageName)
    }

    @Test
    fun `findBestUiNodePoint prefers compact mic button over wide search bar`() {
        val step = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_MOVILINK).steps.first()
        val nodes = listOf(
            UiClickableNode(
                viewId = "app:id/search_bar_container",
                text = "音声で検索",
                contentDescription = null,
                left = 40,
                top = 40,
                right = 960,
                bottom = 120,
                clickable = true,
            ),
            UiClickableNode(
                viewId = "app:id/btn_voice_mic",
                text = null,
                contentDescription = "音声入力",
                left = 840,
                top = 48,
                right = 940,
                bottom = 112,
                clickable = true,
            ),
        )
        val point = VoiceMicSearchPolicy.findBestUiNodePoint(nodes, step, 1000, 600)
        assertNotNull(point)
        assertEquals(0.89f, point!!.xRatio, 0.01f)
        assertEquals(0.133f, point.yRatio, 0.01f)
        assertTrue(point.reason.startsWith("ui_desc:"))
    }

    @Test
    fun `findBestUiNodePoint skips full screen containers`() {
        val step = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI).steps.first()
        val nodes = listOf(
            UiClickableNode(
                viewId = "app:id/search_root",
                text = "検索",
                contentDescription = "検索画面",
                left = 0,
                top = 0,
                right = 1000,
                bottom = 600,
                clickable = false,
            ),
        )
        assertNull(VoiceMicSearchPolicy.findBestUiNodePoint(nodes, step, 1000, 600))
    }

    @Test
    fun `findBestOcrPoint matches direct search text`() {
        val step = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI).steps[0]
        val boxes = listOf(
            OcrTextBox("地図", 40, 500, 120, 560),
            OcrTextBox("検索", 800, 500, 900, 560),
        )
        val point = VoiceMicSearchPolicy.findBestOcrPoint(boxes, step, 1000, 600)
        assertNotNull(point)
        assertEquals(0.85f, point!!.xRatio, 0.01f)
        assertEquals(0.883f, point.yRatio, 0.01f)
        assertEquals("ocr_text:検索", point.reason)
    }

    @Test
    fun `findBestOcrPoint falls back to right edge of search bar for icon-only mic`() {
        val step = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_MOVILINK).steps.first()
        val boxes = listOf(
            OcrTextBox("目的地を検索", 80, 40, 420, 100),
        )
        val point = VoiceMicSearchPolicy.findBestOcrPoint(boxes, step, 1000, 600)
        assertNotNull(point)
        assertTrue(point!!.xRatio in 0.70f..0.96f)
        assertEquals(70f / 600f, point.yRatio, 0.01f)
        assertTrue(point.reason.startsWith("ocr_search_bar_right:"))
    }

    @Test
    fun `shouldSkipFirstStep mirrors micAlreadyFound`() {
        assertTrue(VoiceMicSearchPolicy.shouldSkipFirstStep(true))
        assertFalse(VoiceMicSearchPolicy.shouldSkipFirstStep(false))
    }

    @Test
    fun `findBestUiNodePoint excludes stop voice guide and selects voice search button`() {
        val step = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_MOVILINK).steps.first()
        val nodes = listOf(
            UiClickableNode(
                viewId = "jp.co.toyotaconnected.tlbsapp:id/stop_voice_guide_btn",
                text = null,
                contentDescription = "音声案内停止",
                left = 6,
                top = 104,
                right = 50,
                bottom = 148,
                clickable = true,
            ),
            UiClickableNode(
                viewId = "jp.co.toyotaconnected.tlbsapp:id/voice_search_btn",
                text = null,
                contentDescription = null,
                left = 261,
                top = 12,
                right = 299,
                bottom = 68,
                clickable = true,
            ),
        )
        val point = VoiceMicSearchPolicy.findBestUiNodePoint(nodes, step, 1200, 660)
        assertNotNull(point)
        assertEquals("ui_id:voice", point!!.reason)
        assertEquals(280f / 1200f, point.xRatio, 0.005f)
        assertEquals(40f / 660f, point.yRatio, 0.005f)
    }

    @Test
    fun `isVoiceInputModeActive detects recognizer package, listening UI, and active session`() {
        val micNode = UiClickableNode(
            viewId = "jp.co.toyotaconnected.tlbsapp:id/voice_search_btn",
            text = null,
            contentDescription = null,
            left = 261,
            top = 12,
            right = 299,
            bottom = 68,
            clickable = true,
        )
        val listeningTextNode = UiClickableNode(
            viewId = null,
            text = "お話しください",
            contentDescription = null,
            left = 100,
            top = 200,
            right = 500,
            bottom = 260,
            clickable = false,
        )
        val listeningIdNode = UiClickableNode(
            viewId = "app:id/voice_listening_wave",
            text = null,
            contentDescription = null,
            left = 100,
            top = 200,
            right = 500,
            bottom = 260,
            clickable = false,
        )

        // Recognizer package active
        assertTrue(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = "com.google.android.googlequicksearchbox",
                nodes = emptyList(),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = false,
            ),
        )
        // Listening text / viewId indicators
        assertTrue(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_MOVILINK,
                nodes = listOf(listeningTextNode),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = false,
            ),
        )
        assertTrue(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_MOVILINK,
                nodes = listOf(listeningIdNode),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = false,
            ),
        )
        // Session active and normal map mic button gone (single-step app with visible nodes)
        val unrelatedNode = UiClickableNode(
            viewId = "jp.co.toyotaconnected.tlbsapp:id/map_overlay",
            text = "検索結果",
            contentDescription = null,
            left = 0,
            top = 0,
            right = 300,
            bottom = 100,
            clickable = false,
        )
        assertTrue(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_MOVILINK,
                nodes = listOf(unrelatedNode),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = true,
            ),
        )
        // Yahoo! CarNavi (2-step / Flutter map) must NOT falsely trigger cancel just because sessionActive=true
        assertFalse(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI,
                nodes = emptyList(),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = true,
            ),
        )
        assertFalse(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI,
                nodes = listOf(unrelatedNode),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = true,
            ),
        )
        // Normal map screen with mic button visible is NOT voice input mode
        assertFalse(
            VoiceMicSearchPolicy.isVoiceInputModeActive(
                foregroundPackage = VoiceMicSearchPolicy.PKG_MOVILINK,
                nodes = listOf(micNode),
                displayWidth = 1200,
                displayHeight = 660,
                sessionActive = true,
            ),
        )
    }

    @Test
    fun `findVoiceCancelPoint matches cancel button and excludes guide stop`() {
        val nodes = listOf(
            UiClickableNode(
                viewId = "jp.co.toyotaconnected.tlbsapp:id/guide_stop_btn",
                text = "終了",
                contentDescription = "案内終了",
                left = 220,
                top = 580,
                right = 272,
                bottom = 630,
                clickable = true,
            ),
            UiClickableNode(
                viewId = "app:id/voice_cancel_btn",
                text = "キャンセル",
                contentDescription = "音声入力をキャンセル",
                left = 500,
                top = 480,
                right = 700,
                bottom = 540,
                clickable = true,
            ),
        )
        val point = VoiceMicSearchPolicy.findVoiceCancelPoint(nodes, 1200, 660)
        assertNotNull(point)
        assertEquals(600f / 1200f, point!!.xRatio, 0.005f)
        assertEquals(510f / 660f, point.yRatio, 0.005f)

        // Never matches route stop button alone
        assertNull(VoiceMicSearchPolicy.findVoiceCancelPoint(listOf(nodes[0]), 1200, 660))
    }

    @Test
    fun `findCurrentLocationButtonPoint matches moviLink following_me and generic current location`() {
        val moviLinkNodes = listOf(
            UiClickableNode(
                viewId = "jp.co.toyotaconnected.tlbsapp:id/following_me_btn",
                text = null,
                contentDescription = null,
                left = 1122,
                top = 580,
                right = 1178,
                bottom = 636,
                clickable = true,
            ),
        )
        val moviPoint = VoiceMicSearchPolicy.findCurrentLocationButtonPoint(moviLinkNodes, 1200, 660)
        assertNotNull(moviPoint)
        assertEquals(1150f / 1200f, moviPoint!!.xRatio, 0.005f)
        assertEquals(608f / 660f, moviPoint.yRatio, 0.005f)

        val genericNodes = listOf(
            UiClickableNode(
                viewId = "app:id/btn_recenter",
                text = null,
                contentDescription = "現在地",
                left = 1000,
                top = 500,
                right = 1060,
                bottom = 560,
                clickable = true,
            ),
        )
        val genericPoint = VoiceMicSearchPolicy.findCurrentLocationButtonPoint(genericNodes, 1200, 660)
        assertNotNull(genericPoint)
        assertEquals(1030f / 1200f, genericPoint!!.xRatio, 0.005f)
    }

    @Test
    fun `findBestOcrPoint for mic respects ocrSearchBarRightEdgeFallback flag`() {
        val yahooMicStep = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI).steps.last()
        assertFalse(yahooMicStep.ocrSearchBarRightEdgeFallback)

        val moviMicStep = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_MOVILINK).steps.first()
        val directOnlyStep = moviMicStep.copy(ocrSearchBarRightEdgeFallback = false)
        val shortButtonOnly = listOf(
            OcrTextBox("検索", 80, 500, 160, 560),
        )
        // Step 1 pre-check (and Yahoo! CarNavi step 2) disables fallback so short "検索" / edit_text_view never misfires
        assertNull(VoiceMicSearchPolicy.findBestOcrPoint(shortButtonOnly, directOnlyStep, 1200, 660))
        assertNull(VoiceMicSearchPolicy.findBestOcrPoint(shortButtonOnly, yahooMicStep, 1200, 660))

        // Generic/MoviLink mic step keeps fallback enabled for real search bar labels
        val shortMatch = VoiceMicSearchPolicy.findBestOcrPoint(shortButtonOnly, moviMicStep, 1200, 660)
        assertNotNull(shortMatch)
        assertTrue(shortMatch!!.reason.startsWith("ocr_search_bar_right:"))

        val fullSearchBar = listOf(
            OcrTextBox("目的地を検索", 80, 40, 420, 100),
        )
        val fullMatch = VoiceMicSearchPolicy.findBestOcrPoint(fullSearchBar, moviMicStep, 1200, 660)
        assertNotNull(fullMatch)
        assertTrue(fullMatch!!.reason.startsWith("ocr_search_bar_right:"))
    }

    @Test
    fun `findBestUiNodePoint for Yahoo CarNavi step 2 selects icon_right mic button`() {
        val yahooMicStep = VoiceMicSearchPolicy.specForPackage(VoiceMicSearchPolicy.PKG_YAHOO_CARNAVI).steps.last()
        val nodes = listOf(
            UiClickableNode(
                viewId = "jp.co.yahoo.android.apps.navi:id/icon_right",
                text = null,
                contentDescription = null,
                left = 1080,
                top = 8,
                right = 1112,
                bottom = 40,
                clickable = true,
            ),
        )
        val point = VoiceMicSearchPolicy.findBestUiNodePoint(nodes, yahooMicStep, 1200, 660)
        assertNotNull(point)
        assertEquals("ui_id:icon_right", point!!.reason)
        assertEquals(1096f / 1200f, point.xRatio, 0.005f)
        assertEquals(24f / 660f, point.yRatio, 0.005f)
    }
}
