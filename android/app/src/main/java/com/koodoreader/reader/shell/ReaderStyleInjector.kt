package com.koodoreader.reader.shell

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.StylePipeline
import com.koodoreader.core.designsystem.ThemeSpec
import com.koodoreader.engine.layout.PaginatorOptions
import com.koodoreader.engine.layout.StyleInjector
import com.koodoreader.engine.layout.page.Viewport

/**
 * [StyleInjector] 的默认实现。
 *
 * - 原生侧：复用现有 [ReaderTypography.paginatorOptions]，把 `ReaderSettings`
 *   转成物理像素的 [PaginatorOptions]。
 * - WebView 侧：复用现有 [StylePipeline.userCss]，生成覆盖作者样式的用户 CSS。
 */
class ReaderStyleInjector(
    private val pipeline: StylePipeline = StylePipeline(),
) : StyleInjector {

    override fun paginatorOptions(
        settings: ReaderSettings,
        viewport: Viewport,
    ): PaginatorOptions = ReaderTypography.paginatorOptions(viewport.density, settings)

    override fun css(
        settings: ReaderSettings,
        theme: ThemeSpec?,
        isFixedLayout: Boolean,
    ): String = pipeline.applyUserStyles("", settings, isFixedLayout, theme)
}
