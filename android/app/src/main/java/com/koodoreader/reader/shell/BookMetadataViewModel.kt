package com.koodoreader.reader.shell

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.koodoreader.core.data.KoodoDatabaseProvider
import com.koodoreader.core.data.dao.BookDao
import com.koodoreader.core.data.entity.BookEntity
import com.koodoreader.core.importer.BookMetadata
import com.koodoreader.reader.metadata.CoverDownload
import com.koodoreader.reader.metadata.DoubanDetail
import com.koodoreader.reader.metadata.DoubanDetailParser
import com.koodoreader.reader.metadata.FetchedBookMetadata
import com.koodoreader.reader.metadata.PublicMetadataSearch
import com.koodoreader.reader.translate.AppHttpTransport
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import kotlinx.coroutines.withContext

sealed interface BookMetadataSearchUiState {
    data object Idle : BookMetadataSearchUiState
    data object Loading : BookMetadataSearchUiState
    data class Results(val items: List<FetchedBookMetadata>) : BookMetadataSearchUiState
    data object Empty : BookMetadataSearchUiState
    data object Failed : BookMetadataSearchUiState
}

sealed interface BookMetadataUiState {
    data object Idle : BookMetadataUiState
    data object Saving : BookMetadataUiState
    data object Saved : BookMetadataUiState
    data class Error(val message: String) : BookMetadataUiState
}

/** 豆瓣详情页按需增强：选中搜索结果后拉取详情，补全出版社/简介等空字段。 */
sealed interface DoubanDetailUiState {
    data object Idle : DoubanDetailUiState
    data object Loading : DoubanDetailUiState
    data class Ready(val url: String, val detail: DoubanDetailParser.Detail) : DoubanDetailUiState
    data object Unavailable : DoubanDetailUiState
}

class BookMetadataViewModel(app: Application) : AndroidViewModel(app) {
    private val bookDao = KoodoDatabaseProvider.get(app).bookDao()
    private val _state = MutableStateFlow<BookMetadataUiState>(BookMetadataUiState.Idle)
    val state: StateFlow<BookMetadataUiState> = _state

    private val _searchState = MutableStateFlow<BookMetadataSearchUiState>(BookMetadataSearchUiState.Idle)
    val searchState: StateFlow<BookMetadataSearchUiState> = _searchState

    private val _detailState = MutableStateFlow<DoubanDetailUiState>(DoubanDetailUiState.Idle)
    val detailState: StateFlow<DoubanDetailUiState> = _detailState

    fun save(bookKey: String, draft: BookMetadata, coverUrl: String? = null) {
        if (_state.value is BookMetadataUiState.Saving) return
        _state.value = BookMetadataUiState.Saving
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val booksDir = File(app.filesDir, "books")
                    saveBookMetadata(bookDao, bookKey, draft, booksDir)
                    val url = coverUrl?.trim().orEmpty()
                    if (url.isNotEmpty()) {
                        val cover = CoverDownload.fetchBookCover(url)
                        if (cover != null) {
                            CoverStore(app).save(bookKey, cover)
                        }
                    }
                }
                _state.value = BookMetadataUiState.Saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = BookMetadataUiState.Error(e.message ?: "Unknown error")
            }
        }
    }

    fun reset() {
        _state.value = BookMetadataUiState.Idle
        _searchState.value = BookMetadataSearchUiState.Idle
        _detailState.value = DoubanDetailUiState.Idle
    }

    /** 多公开源链式检索；有 ISBN 时优先按 ISBN 查。 */
    fun searchOnline(name: String, author: String, isbn: String) {
        if (_searchState.value is BookMetadataSearchUiState.Loading) return
        _searchState.value = BookMetadataSearchUiState.Loading
        viewModelScope.launch {
            // 元数据检索快速超时：单个源失败快速跳过，不拖慢整条链。
            val transport = AppHttpTransport(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
            val cacheDir = File(getApplication<Application>().cacheDir, "book-metadata")
            val result = withContext(Dispatchers.IO) {
                runCatching { PublicMetadataSearch.search(transport, name, author, isbn, cacheDir) }
            }
            _searchState.value = result.fold(
                onSuccess = { items ->
                    if (items.isEmpty()) BookMetadataSearchUiState.Empty
                    else BookMetadataSearchUiState.Results(items)
                },
                onFailure = { BookMetadataSearchUiState.Failed },
            )
        }
    }

    fun clearSearch() {
        _searchState.value = BookMetadataSearchUiState.Idle
        _detailState.value = DoubanDetailUiState.Idle
    }

    /** 选中豆瓣结果后按需拉取详情页（快速超时，失败静默降级为不可用）。 */
    fun fetchDoubanDetail(url: String) {
        if (url.isBlank()) return
        if (_detailState.value is DoubanDetailUiState.Loading) return
        _detailState.value = DoubanDetailUiState.Loading
        viewModelScope.launch {
            val transport = AppHttpTransport(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
            val detail = withContext(Dispatchers.IO) {
                runCatching { DoubanDetail.fetch(transport, url) }.getOrElse { null }
            }
            _detailState.value = detail?.let {
                DoubanDetailUiState.Ready(url, it)
            } ?: DoubanDetailUiState.Unavailable
        }
    }
}

internal suspend fun saveBookMetadata(
    bookDao: BookDao,
    bookKey: String,
    draft: BookMetadata,
    booksDir: File? = null,
): BookEntity {
    val latest = requireNotNull(bookDao.getByKey(bookKey)) { "Book not found" }
    val edited = BookMetadataEditor.validate(latest, draft)
    val renamed = if (booksDir != null && edited.name != latest.name) {
        BookFileMover.renameFile(edited, edited.name.orEmpty(), booksDir)
    } else {
        edited
    }
    try {
        bookDao.upsert(renamed)
    } catch (t: Throwable) {
        val newPath = renamed.path
        val oldPath = latest.path
        if (newPath != null && oldPath != null && newPath != oldPath) {
            File(newPath).let { dest ->
                val source = File(oldPath)
                if (dest.isFile && !source.exists() && !dest.renameTo(source)) {
                    t.addSuppressed(IOException("Cannot roll back rename to $oldPath"))
                }
            }
        }
        throw t
    }
    return renamed
}