package com.koodoreader.engine.layout.page

/**
 * 分页引擎的两种实现策略。
 *
 * - [WEB_VIEW]：Compose 外层 + 内嵌 WebView，注入 foliate 风格 JS 做分页/定位；
 *   排版还原交给浏览器内核（策略 A，默认）。
 * - [NATIVE_STATIC_LAYOUT]：纯 Compose 原生自绘分页预留策略（策略 B）。
 *   当前引擎基于 [com.koodoreader.engine.layout.LayoutEngine] 自绘，
 *   并显式预留 `android.text.StaticLayout` / `AnnotatedString` 替换接口，
 *   不编造具体 API。
 */
enum class PageEngineStrategy {
    WEB_VIEW,
    NATIVE_STATIC_LAYOUT,
}
