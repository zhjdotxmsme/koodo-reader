package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncSettingsCodecTest {

    @Test
    fun `defaults are autoSync off, 15 minutes, wifiOnly on, no encryption`() {
        val settings = SyncSettingsCodec.decode(emptyMap())
        assertFalse(settings.autoSync)
        assertEquals(15, settings.intervalMinutes)
        assertTrue(settings.wifiOnly)
        assertFalse(settings.encryptBeforeUpload)
    }

    @Test
    fun `encode-decode round-trips every field`() {
        val settings = SyncSettings(
            autoSync = true,
            intervalMinutes = 30,
            wifiOnly = false,
            encryptBeforeUpload = true,
        )
        assertEquals(settings, SyncSettingsCodec.decode(SyncSettingsCodec.encode(settings)))
    }

    @Test
    fun `invalid values fall back instead of throwing`() {
        val settings = SyncSettingsCodec.decode(
            mapOf(
                SyncSettingsCodec.KEY_INTERVAL to "not-a-number",
                SyncSettingsCodec.KEY_WIFI_ONLY to "banana",
            ),
        )
        assertEquals(15, settings.intervalMinutes)
        // wifiOnly defaults to true; only "false" (any case) turns it off.
        assertTrue(settings.wifiOnly)
    }

    @Test
    fun `interval is clamped into the safe range`() {
        assertEquals(1, SyncSettings(intervalMinutes = 0).intervalMinutesSafe)
        assertEquals(SyncSettings.MAX_INTERVAL_MINUTES, SyncSettings(intervalMinutes = 99_999).intervalMinutesSafe)
        assertEquals(15, SyncSettings(intervalMinutes = 15).intervalMinutesSafe)
    }
}

class SyncGateTest {

    private fun settings(wifiOnly: Boolean, autoSync: Boolean = true) =
        SyncSettings(wifiOnly = wifiOnly, autoSync = autoSync)

    @Test
    fun `wifiOnly blocks metered uploads`() {
        assertFalse(SyncGate.canUpload(settings(wifiOnly = true), SyncGate.NetworkKind.METERED))
    }

    @Test
    fun `wifiOnly allows wifi uploads`() {
        assertTrue(SyncGate.canUpload(settings(wifiOnly = true), SyncGate.NetworkKind.WIFI))
    }

    @Test
    fun `no network blocks every upload`() {
        assertFalse(SyncGate.canUpload(settings(wifiOnly = false), SyncGate.NetworkKind.NONE))
        assertFalse(SyncGate.canUpload(settings(wifiOnly = true), SyncGate.NetworkKind.NONE))
    }

    @Test
    fun `wifiOnly off allows metered uploads`() {
        assertTrue(SyncGate.canUpload(settings(wifiOnly = false), SyncGate.NetworkKind.METERED))
    }
}
