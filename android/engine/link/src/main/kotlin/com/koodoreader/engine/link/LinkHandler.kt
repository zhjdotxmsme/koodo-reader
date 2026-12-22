package com.koodoreader.engine.link

/**
 * 链接/脚注点击的处理器抽象。
 *
 * [LinkRouter] 已经是纯决策层，但它是“函数式”的：输入 href/footnote，输出
 * [LinkAction]。阅读器在多个地方需要同一套决策（WebView 原生事件、Compose 层
 * 目录跳转、未来 native 渲染层的锚点），所以用 [LinkHandler] 提供一个可注入的
 * 统一入口。
 *
 * 实现类可以附加 #anchor 解析、日志、策略注入等横切关注点，而不改变
 * [LinkRouter] 的语义。
 */
interface LinkHandler {

    /** 处理一个链接点击事件。 */
    fun handle(event: LinkClickEvent): LinkAction

    /** 两参数便捷形式（与 `link-clicked` payload 字段一一对应）。 */
    fun handle(href: String, footnote: String): LinkAction =
        handle(LinkClickEvent(href, footnote))
}
