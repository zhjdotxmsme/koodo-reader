package com.koodoreader.engine.layout

import com.koodoreader.core.designsystem.ReaderSettings
import com.koodoreader.core.designsystem.ThemeSpec
import com.koodoreader.engine.layout.page.Viewport

/**
 * 将 [ReaderSettings] 同时转成原生排版输入 [PaginatorOptions] 与 WebView CSS
 * 的抽象。
 *
 * 模块⑤的目标：让 native 轨道与 WebView 轨道从同一处读取设置，避免两边分别
 * 换算后边距/字号/行高等字段漂移。
 */
interface StyleInjector {

    /**
     * 原生排版选项。
     *
     * @param settings 阅读器设置。
     * @param viewport 视口尺寸与密度；[Viewport.density] 用于把 dp/sp 转成 px。
     */
    fun paginatorOptions(
        settings: ReaderSettings,
        viewport: Viewport,
    ): PaginatorOptions

    /**
     * WebView 使用的用户 CSS。
     *
     * @param settings 阅读器设置。
     * @param theme 当前主题颜色；null 表示不注入主题色。
     * @param isFixedLayout 固定版式书籍不应被读者样式覆盖。
     */
    fun css(
        settings: ReaderSettings,
        theme: ThemeSpec?,
        isFixedLayout: Boolean,
    ): String
}
