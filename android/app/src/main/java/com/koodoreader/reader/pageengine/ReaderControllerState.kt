package com.koodoreader.reader.pageengine

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.koodoreader.engine.layout.page.BookRef
import com.koodoreader.engine.layout.page.PageEngine
import com.koodoreader.engine.link.LinkHandler

/**
 * 创建与当前 [androidx.lifecycle.LifecycleOwner] 同生命周期的 [ReaderController]。
 *
 * 当 Composable 离开组合时自动 [ReaderController.close]。
 */
@Composable
fun rememberReaderController(
    engine: PageEngine,
    progressRepository: ProgressRepository,
    linkHandler: LinkHandler,
    bookId: String,
    bookRef: BookRef,
): ReaderController {
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(engine, progressRepository, linkHandler, bookId, bookRef) {
        ReaderController(
            scope = lifecycleOwner.lifecycleScope,
            engine = engine,
            progressRepository = progressRepository,
            linkHandler = linkHandler,
            bookId = bookId,
            bookRef = bookRef,
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    return controller
}
