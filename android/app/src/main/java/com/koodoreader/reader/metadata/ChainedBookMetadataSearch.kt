package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.reader.AppLog
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * 并行请求公开书目源（fan-out）；单源失败或空结果不影响其余源，合并去重后返回。
 *
 * 国内源（国外源在国内网络不可达/限流，已移除）：
 *  - 豆瓣联想（subject_suggest）：书名命中稳、封面可靠；ISBN 查询实测返回空；
 *  - NeoDB 目录搜索：ISBN 精确查询直接命中，自带简介/出版社/评分。
 * 排序豆瓣在前（封面可靠），NeoDB 补 ISBN/简介并兜底 ISBN 死路；
 * 同一本书（去重键相同）字段互补合并，空字段用后到者补齐。
 */
object ChainedBookMetadataSearch {

    private const val MAX_TOTAL = 12

    private val providers: List<BookMetadataSearchProvider> = listOf(
        DoubanBookMetadataProvider,
        NeoDbBookMetadataProvider,
    )

    suspend fun search(
        transport: HttpTransport,
        request: MetadataSearchRequest,
    ): List<FetchedBookMetadata> {
        if (!request.hasUsableQuery()) return emptyList()
        val batches = coroutineScope {
            providers.map { provider ->
                async {
                    runCatching { provider.search(transport, request) }
                        .onSuccess {
                            AppLog.i("BookMetadata", "${provider.id}: ${it.size} results")
                        }
                        .onFailure {
                            AppLog.w(
                                "BookMetadata",
                                "${provider.id} failed: ${it.javaClass.simpleName}: " +
                                    it.message.orEmpty().take(120),
                            )
                        }
                        .getOrElse { emptyList() }
                }
            }.map { it.await() }
        }
        val merged = LinkedHashMap<String, FetchedBookMetadata>()
        for (batch in batches) {
            for (item in batch) {
                val key = dedupeKey(item)
                val existing = merged[key]
                merged[key] = if (existing == null) item else mergeFill(existing, item)
            }
        }
        return merged.values.take(MAX_TOTAL).toList()
    }

    /** 同一本书字段互补：以 base 为主，base 为空的字段取 extra 的非空值。 */
    internal fun mergeFill(base: FetchedBookMetadata, extra: FetchedBookMetadata): FetchedBookMetadata =
        base.copy(
            author = base.author.ifBlank { extra.author },
            publisher = base.publisher.ifBlank { extra.publisher },
            description = base.description.ifBlank { extra.description },
            coverUrl = base.coverUrl.ifBlank { extra.coverUrl },
            isbn = base.isbn.ifBlank { extra.isbn },
        )

    internal fun dedupeKey(item: FetchedBookMetadata): String {
        val isbn = item.isbn.trim().lowercase()
        if (isbn.isNotEmpty()) return "isbn:$isbn"
        val n = item.name.trim().lowercase()
        val a = item.author.trim().lowercase()
        return "$n|$a"
    }
}
