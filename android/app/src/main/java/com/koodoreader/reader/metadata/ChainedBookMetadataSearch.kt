package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpTransport

/**
 * 依次请求公开书目源；单个失败或空结果时继续下一个，合并去重后返回。
 *
 * 国内源优先（国外源在国内网络不可达/限流，已移除）：
 *  - 豆瓣联想（subject_suggest，国内可用性实测 200）；
 *  - ISBN 精确查询附带豆瓣详情页解析，补全出版社/简介/ISBN13。
 */
object ChainedBookMetadataSearch {

    private const val MAX_TOTAL = 12

    private val isbnFirst: List<BookMetadataSearchProvider> = listOf(
        DoubanBookMetadataProvider,
    )

    private val titleFirst: List<BookMetadataSearchProvider> = listOf(
        DoubanBookMetadataProvider,
    )

    suspend fun search(
        transport: HttpTransport,
        request: MetadataSearchRequest,
    ): List<FetchedBookMetadata> {
        if (!request.hasUsableQuery()) return emptyList()
        val providers = if (request.normalizedIsbn() != null) isbnFirst else titleFirst
        val merged = LinkedHashMap<String, FetchedBookMetadata>()
        for (provider in providers) {
            val batch = runCatching {
                provider.search(transport, request)
            }.getOrElse { emptyList() }
            for (item in batch) {
                val key = dedupeKey(item)
                if (!merged.containsKey(key)) {
                    merged[key] = item
                }
            }
            if (merged.size >= MAX_TOTAL) break
        }
        return merged.values.take(MAX_TOTAL).toList()
    }

    internal fun dedupeKey(item: FetchedBookMetadata): String {
        val isbn = item.isbn.trim().lowercase()
        if (isbn.isNotEmpty()) return "isbn:$isbn"
        val n = item.name.trim().lowercase()
        val a = item.author.trim().lowercase()
        return "$n|$a"
    }
}