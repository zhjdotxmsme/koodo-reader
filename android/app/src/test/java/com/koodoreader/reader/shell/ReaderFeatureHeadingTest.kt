package com.koodoreader.reader.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderFeatureHeadingTest {

    @Test
    fun heading_scale_survives_map_roundtrip_and_defaults_to_one() {
        assertEquals(1f, ReaderFeatureState().headingScale)
        val custom = ReaderFeatureState(headingScale = 1.35f)
        val restored = ReaderFeatureCodec.fromMap(ReaderFeatureCodec.toMap(custom))
        assertEquals(1.35f, restored.headingScale, 0.0001f)
    }

    @Test
    fun heading_scale_clamps_and_emits_css_only_when_non_default() {
        assertFalse(ReaderFeatureCodec.userStylesheet(ReaderFeatureState()).contains("h1 {"))
        val css = ReaderFeatureCodec.userStylesheet(ReaderFeatureState(headingScale = 1.2f))
        assertTrue(css.contains("h1 {"))
        assertTrue(css.contains("em !important"))
        assertEquals(0.8f, ReaderFeatureCodec.clampedHeadingScale(ReaderFeatureState(headingScale = 0.1f)))
        assertEquals(1.5f, ReaderFeatureCodec.clampedHeadingScale(ReaderFeatureState(headingScale = 3f)))
    }

    @Test
    fun snapped_margin_is_non_negative_even_grid_value() {
        assertEquals(0f, ReaderFeatureCodec.snappedMargin(-10f))
        assertEquals(0f, ReaderFeatureCodec.snappedMargin(0.8f))
        assertEquals(2f, ReaderFeatureCodec.snappedMargin(1.2f))
        assertEquals(4f, ReaderFeatureCodec.snappedMargin(3f))
        assertEquals(48f, ReaderFeatureCodec.snappedMargin(80f))
    }
}
