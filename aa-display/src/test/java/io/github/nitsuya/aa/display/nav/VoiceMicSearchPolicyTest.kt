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
}
