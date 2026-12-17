package com.koodoreader.core.sync

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SyncObfuscationTest {

    private val payload = SyncSnapshotCodec
        .encode(SyncSnapshot.fixture())
        .toByteArray(Charsets.UTF_8)

    @Test
    fun `encode-decode round-trips the snapshot bytes`() {
        val blob = SyncObfuscation.encode(payload)
        assertArrayEquals(payload, SyncObfuscation.decode(blob))
    }

    @Test
    fun `encoded blob does not leak plain json`() {
        val blob = SyncObfuscation.encode(payload).toString(Charsets.UTF_8)
        // Title/CFI strings from the fixture must not appear verbatim.
        assertFalse(blob.contains("Title"))
        assertFalse(blob.contains("epubcfi"))
        assertFalse(blob.contains("\"books\""))
        assertTrue(blob.startsWith(SyncObfuscation.MAGIC))
    }

    @Test
    fun `custom secret round-trips and differs from default`() {
        val blob = SyncObfuscation.encode(payload, "device-secret-42")
        assertArrayEquals(payload, SyncObfuscation.decode(blob, "device-secret-42"))
        val defaultBlob = SyncObfuscation.encode(payload)
        assertFalse(blob.contentEquals(defaultBlob))
    }

    @Test
    fun `decode rejects a blob made with a different secret length`() {
        val blob = SyncObfuscation.encode(payload, "short")
        assertThrows(SyncObfuscationException::class.java) {
            SyncObfuscation.decode(blob, "a-much-longer-secret")
        }
    }

    @Test
    fun `decode rejects plain json`() {
        assertThrows(SyncObfuscationException::class.java) {
            SyncObfuscation.decode(payload)
        }
    }

    @Test
    fun `decode rejects truncated and corrupt blobs`() {
        val blob = SyncObfuscation.encode(payload)
        assertThrows(SyncObfuscationException::class.java) {
            SyncObfuscation.decode(blob.copyOfRange(0, 8))
        }
        val corrupted = blob.toString(Charsets.UTF_8)
            .replaceRange(SyncObfuscation.MAGIC.length + 2, SyncObfuscation.MAGIC.length + 3, "!")
        assertThrows(Exception::class.java) { SyncObfuscation.decode(corrupted.toByteArray()) }
    }

    @Test
    fun `empty payload round-trips`() {
        val blob = SyncObfuscation.encode(ByteArray(0))
        assertEquals(0, SyncObfuscation.decode(blob).size)
    }
}
