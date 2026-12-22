package com.koodoreader.engine.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LayoutTokensFourMarginsTest {

    @Test
    fun `four independent margins define content box`() {
        val tokens = LayoutTokens(
            viewportWidthPx = 400f,
            viewportHeightPx = 800f,
            marginTopPx = 10f,
            marginRightPx = 20f,
            marginBottomPx = 30f,
            marginLeftPx = 40f,
        )
        assertEquals(400f - 20f - 40f, tokens.contentWidthPx)
        assertEquals(800f - 10f - 30f, tokens.contentHeightPx)
        assertEquals(10f, tokens.contentTopPx)
        assertEquals(40f, tokens.columnLeftPx(0, 1))
    }

    @Test
    fun `legacy symmetric margins still default four margins`() {
        val tokens = LayoutTokens(
            viewportWidthPx = 400f,
            viewportHeightPx = 800f,
            marginHorizontalPx = 24f,
            marginVerticalPx = 32f,
        )
        assertEquals(24f, tokens.marginRightPx)
        assertEquals(24f, tokens.marginLeftPx)
        assertEquals(32f, tokens.marginTopPx)
        assertEquals(32f, tokens.marginBottomPx)
        assertEquals(400f - 48f, tokens.contentWidthPx)
        assertEquals(800f - 64f, tokens.contentHeightPx)
    }

    @Test
    fun `negative margins expand the content box`() {
        val tokens = LayoutTokens(
            viewportWidthPx = 400f,
            viewportHeightPx = 800f,
            marginTopPx = -20f,
            marginBottomPx = -20f,
            marginLeftPx = -20f,
            marginRightPx = -20f,
        )
        assertEquals(440f, tokens.contentWidthPx)
        assertEquals(840f, tokens.contentHeightPx)
    }

    @Test
    fun `out of range horizontal margins throw`() {
        assertThrows<IllegalArgumentException> {
            LayoutTokens(
                viewportWidthPx = 400f,
                viewportHeightPx = 800f,
                marginLeftPx = -500f,
                marginRightPx = 0f,
            )
        }
    }
}
