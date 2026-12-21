package com.koodoreader.reader.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置搜索：多词 AND、大小写不敏感、匹配分组/标题/说明。 */
class SettingsSearchTest {

    @Test
    fun `empty query matches everything`() {
        assertTrue(settingsMatches("Data", "Trash", null, ""))
        assertTrue(settingsMatches("Data", "Trash", null, "   "))
    }

    @Test
    fun `matches title, summary and section`() {
        assertTrue(settingsMatches("Data", "Backup / restore", "Export or import", "backup"))
        assertTrue(settingsMatches("Data", "Backup / restore", "Export or import", "export"))
        assertTrue(settingsMatches("Data", "Backup / restore", null, "data"))
    }

    @Test
    fun `multiple terms must all match`() {
        assertTrue(settingsMatches("Data", "Backup / restore", "Export or import a full library backup", "backup export"))
        assertFalse(settingsMatches("Data", "Backup / restore", "Export or import", "backup dictionary"))
    }

    @Test
    fun `case is ignored`() {
        assertTrue(settingsMatches("Data", "Backup / restore", null, "BACKUP"))
    }
}
