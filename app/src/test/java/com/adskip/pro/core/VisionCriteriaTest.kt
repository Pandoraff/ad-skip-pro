package com.adskip.pro.core

import com.adskip.pro.core.detect.Ambiguity
import com.adskip.pro.core.detect.ProbeFrame
import com.adskip.pro.core.detect.ScreenshotArbiter
import com.adskip.pro.core.rules.M6VisionFallbackModule
import com.adskip.pro.core.vision.BottomHintBar
import com.adskip.pro.core.vision.OrangeButton
import com.adskip.pro.core.vision.Pillarbox
import com.adskip.pro.core.vision.rowSourceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionCriteriaTest {

    @Test
    fun bottomHintBarDetectsPureBlackBarWithCenteredWhiteTextAndRejectsSolidBlack() {
        val w = 400
        val h = 800
        val pixels = IntArray(w * h) { 0xFF336699.toInt() }
        for (y in 720 until h) {
            for (x in 0 until w) {
                pixels[y * w + x] = 0xFF0A0A0A.toInt()
            }
        }
        for (y in 754..762) {
            for (x in 160..240) {
                if ((x - 160) % 12 < 4) {
                    pixels[y * w + x] = 0xFFFFFFFF.toInt()
                }
            }
        }

        val hitEvidence = BottomHintBar.detect(w, h, rowSourceOf(pixels, w))
        assertTrue("Expected hint bar hit, got: ${hitEvidence.describe()}", hitEvidence.hit)

        val pureBlack = IntArray(w * h) { 0xFF000000.toInt() }
        val missEvidence = BottomHintBar.detect(w, h, rowSourceOf(pureBlack, w))
        assertFalse(missEvidence.hit)
    }

    @Test
    fun orangeButtonDetectsLandscapeWideBarAndRequiresTwoFramesInArbiter() {
        val w = 800
        val h = 400
        val pixels = IntArray(w * h) { 0xFF202020.toInt() }
        for (y in 300 until 348) {
            for (x in 200 until 600) {
                pixels[y * w + x] = 0xFFEF8E3E.toInt()
            }
        }
        val orange = OrangeButton.detect(w, h, rowSourceOf(pixels, w))
        assertTrue("Expected orange bar hit, got: ${orange.describe()}", orange.hit)

        val pillar = Pillarbox.detect(w, h, rowSourceOf(pixels, w))
        val hint = BottomHintBar.detect(w, h, rowSourceOf(pixels, w))

        val arbiter = ScreenshotArbiter()
        val amb = Ambiguity(landscape = true, contentless = false)

        val e1 = arbiter.evaluate(ProbeFrame(seq = 1, orange = orange, hint = hint, pillar = pillar), amb, emptySet())
        assertNull(e1.fired)
        assertTrue(e1.needConfirm)

        val e1Dup = arbiter.evaluate(ProbeFrame(seq = 1, orange = orange, hint = hint, pillar = pillar), amb, emptySet())
        assertNull(e1Dup.fired)

        val e2 = arbiter.evaluate(ProbeFrame(seq = 2, orange = orange, hint = hint, pillar = pillar), amb, emptySet())
        assertNotNull(e2.fired)
        assertEquals(M6VisionFallbackModule.RULE_ORANGE_BUTTON, e2.fired?.ruleId)
    }
}
