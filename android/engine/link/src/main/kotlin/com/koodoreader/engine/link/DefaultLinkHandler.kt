package com.koodoreader.engine.link

/**
 * [LinkHandler] 的默认实现。
 *
 * @param router 底层决策路由器；默认使用与 WebView track 行为对齐的
 *   [LinkRouter.DEFAULT]。
 * @param anchorResolver 对 `#anchor` 链接的二次解析。纯 [LinkRouter] 把
 *   `#anchor` 归类为 [LinkKind.ANCHOR] 并产生 [LinkAction.None]（由页面自己
 *   处理），但在阅读器里很多 `#anchor` 实际上对应目录/脚注目标，调用者可以
 *   通过 [anchorResolver] 把 anchor 映射为 [LinkAction.InternalJump] 或其他
 *   动作。返回 null 或 [LinkAction.None] 时保持原决策。
 */
class DefaultLinkHandler(
    private val router: LinkRouter = LinkRouter.DEFAULT,
    private val anchorResolver: (String) -> LinkAction? = { null },
) : LinkHandler {

    override fun handle(event: LinkClickEvent): LinkAction {
        // 脚注字段优先 —— 与 LinkRouter.routeEvent 和 NativeEventDispatcher
        // 的契约保持一致。
        if (event.footnote.isNotBlank()) {
            return router.routeEvent(event)
        }
        val action = router.route(event.href)
        if (action !is LinkAction.None) return action

        // #anchor 回调查询：让调用者有机会把锚点转成内部跳转。
        if (event.href.startsWith("#")) {
            return anchorResolver(event.href)?.takeIf { it !is LinkAction.None }
                ?: LinkAction.None
        }
        return LinkAction.None
    }
}
