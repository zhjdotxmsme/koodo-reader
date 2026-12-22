package com.koodoreader.engine.layout.page

/**
 * 分页引擎的统一导航命令。
 *
 * 所有定位都禁止页码：EPUB/MOBI 使用 CFI 或章节 + 章节内 fraction；
 * TXT 使用字符偏移（由上层转换为 [GotoChapter] + offset）。
 */
sealed interface RenderCommand {

    /** 通过 CFI 定位（EPUB/MOBI 跨平台锚点）。 */
    data class GotoCfi(val cfi: String) : RenderCommand

    /**
     * 通过 spine 章节索引 + 章节内偏移定位。
     *
     * @param sectionIndex spine 中的 0-based 章节索引。
     * @param offset 章节内偏移：
     *   - EPUB/MOBI：字符偏移或 fraction（由具体引擎解释）。
     *   - TXT：字符偏移。
     */
    data class GotoChapter(val sectionIndex: Int, val offset: Int = 0) : RenderCommand

    /**
     * 通过 spine 章节索引 + 章节内 fraction 定位。
     *
     * 用于从持久化的 [ReadingPosition] 恢复位置；TXT 等纯文本格式可忽略
     * [sectionIndex] 或把整本书视为单章处理。
     *
     * @param sectionIndex spine 中的 0-based 章节索引。
     * @param fraction 章节内进度，0.0..1.0。
     */
    data class GotoFraction(val sectionIndex: Int, val fraction: Float) : RenderCommand
}
