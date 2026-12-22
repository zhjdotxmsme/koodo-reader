package com.koodoreader.engine.layout.page

/**
 * 渲染视口，设备物理像素。
 */
data class Viewport(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
) {
    init {
        require(widthPx > 0) { "viewport width must be > 0 (was $widthPx)" }
        require(heightPx > 0) { "viewport height must be > 0 (was $heightPx)" }
        require(density > 0f) { "density must be > 0 (was $density)" }
    }
}
