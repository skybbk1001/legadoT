package io.legado.app.data.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import io.legado.app.data.entities.BookSource
import java.io.ByteArrayOutputStream

private const val CHUNK_BYTES = 512 * 1024

/** 列名仅来自下方的固定列表。按字节分块，全部拼好再解码，避免截断中文或 emoji。 */
internal fun BookSourceDao.restoreSourceText(source: BookSource): BookSource {
    fun text(column: String): String? {
        val sql = "select substr(cast(`$column` as blob), ?, ?) from book_sources where bookSourceUrl = ?"
        fun chunk(offset: Int) = sourceChunk(
            SimpleSQLiteQuery(sql, arrayOf<Any>(offset + 1, CHUNK_BYTES, source.bookSourceUrl))
        )
        val first = chunk(0) ?: return null
        if (first.size < CHUNK_BYTES) return first.decodeToString()
        val bytes = ByteArrayOutputStream(CHUNK_BYTES * 2)
        bytes.write(first)
        do {
            val next = checkNotNull(chunk(bytes.size()))
            bytes.write(next)
        } while (next.size == CHUNK_BYTES)
        return bytes.toString("UTF-8")
    }

    val converters = BookSource.Converters()
    return source.apply {
        bookUrlPattern = text("bookUrlPattern")
        jsLib = text("jsLib")
        concurrentRate = text("concurrentRate")
        header = text("header")
        loginUrl = text("loginUrl")
        loginUi = text("loginUi")
        loginCheckJs = text("loginCheckJs")
        coverDecodeJs = text("coverDecodeJs")
        bookSourceComment = text("bookSourceComment")
        variableComment = text("variableComment")
        exploreUrl = text("exploreUrl")
        exploreScreen = text("exploreScreen")
        searchUrl = text("searchUrl")
        ruleExplore = converters.stringToExploreRule(text("ruleExplore"))
        ruleSearch = converters.stringToSearchRule(text("ruleSearch"))
        ruleBookInfo = converters.stringToBookInfoRule(text("ruleBookInfo"))
        ruleToc = converters.stringToTocRule(text("ruleToc"))
        ruleContent = converters.stringToContentRule(text("ruleContent"))
        ruleReview = converters.stringToReviewRule(text("ruleReview"))
        mainJs = text("mainJs")
    }
}
