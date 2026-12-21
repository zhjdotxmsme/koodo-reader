package com.koodoreader.core.importer

/**
 * 导入比对策略（对照 Reeden「导入书籍策略」）。
 *
 * 同名判断由 [TitleMatcher] 完成；三个策略对“同一本书、同一格式”的处理：
 *  - [CONTENT_DEDUPE]（默认）：文件内容相同（MD5）才跳过；
 *  - [TITLE_DEDUPE]：书名相同即跳过，即使内容不同；
 *  - [TITLE_OVERWRITE]：书名相同则用新文件覆盖旧文件（内容相同或字数更少时跳过），
 *    保留原书的 key 与元数据，只更新文件相关字段。
 */
enum class ImportStrategy {
    CONTENT_DEDUPE,
    TITLE_DEDUPE,
    TITLE_OVERWRITE,
}

/** 导入记录里“被跳过”的一本书及原因。 */
data class SkippedBook(
    val name: String,
    val reason: SkipReason,
)

/** 跳过的具体原因（导入记录对话框按此分组）。 */
enum class SkipReason {
    /** 文件内容相同（MD5）。 */
    CONTENT_DUPLICATE,

    /** 同名判断命中，按“按书名去重”策略跳过。 */
    TITLE_DUPLICATE,

    /** 按书名覆盖导入，但新文件字数不多于旧文件。 */
    FEWER_WORDS,
}

/** 一次“同名覆盖导入”的结果：旧行 + 更新后的行 + 新文件的测量值。 */
data class OverwrittenBook(
    val existing: BookRecord,
    val record: BookRecord,
    val stats: BookStats.Stats = BookStats.Stats.UNKNOWN,
)
