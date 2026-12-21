package com.koodoreader.reader.metadata

/** One bibliographic hit from a public metadata API (no AI). */
data class FetchedBookMetadata(
    val name: String,
    val author: String,
    val publisher: String,
    val description: String,
    val coverUrl: String = "",
    val isbn: String = "",
    /** Provider id for UI: douban, neodb */
    val source: String = "",
    /** 命中条目的详情页地址（选中后按需拉取，补全出版社/简介等空字段）。 */
    val detailUrl: String = "",
)