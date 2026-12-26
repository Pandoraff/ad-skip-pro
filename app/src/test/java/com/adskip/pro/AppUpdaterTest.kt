package com.adskip.pro

import com.adskip.pro.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun parseVersionCodeFromTag_handlesStandardAndPrefixedTags() {
        assertEquals(10400, AppUpdater.parseVersionCodeFromTag("v1.4.0"))
        assertEquals(10302, AppUpdater.parseVersionCodeFromTag("1.3.2"))
        assertEquals(20100, AppUpdater.parseVersionCodeFromTag("V2.1"))
        assertEquals(0, AppUpdater.parseVersionCodeFromTag("latest"))
    }
}
