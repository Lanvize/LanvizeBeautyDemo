package com.lanvize.beauty.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInfoTest {

    @Test
    fun `fromJson parses full payload`() {
        val json = """
            {
              "hasNewVersion": true,
              "isForceUpdate": true,
              "newVersion": "1.5.4",
              "desc": "Brand new UI",
              "url": "https://example.com/app.apk"
            }
        """.trimIndent()

        val info = UpdateInfo.fromJson(json)!!
        assertTrue(info.hasNewVersion)
        assertTrue(info.isForceUpdate)
        assertEquals("1.5.4", info.newVersion)
        assertEquals("Brand new UI", info.desc)
        assertEquals("https://example.com/app.apk", info.url)
    }

    @Test
    fun `fromJson applies safe defaults for missing fields`() {
        val info = UpdateInfo.fromJson("{}")!!
        assertFalse(info.hasNewVersion)
        assertFalse(info.isForceUpdate)
        assertEquals("", info.newVersion)
        assertEquals("", info.desc)
        assertEquals("", info.url)
    }

    @Test
    fun `fromJson returns null for invalid json`() {
        assertNull(UpdateInfo.fromJson("not json"))
        assertNull(UpdateInfo.fromJson(""))
    }
}
