@file:Suppress("unused")

package io.legado.app.utils

import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.dataUriRegex
import java.lang.Character.codePointCount
import java.lang.Character.offsetByCodePoints
import java.util.regex.Pattern

fun String?.safeTrim() = if (this.isNullOrBlank()) null else this.trim()

fun String?.isContentScheme(): Boolean = this?.startsWith("content://") == true

fun String?.isUri(): Boolean {
    this ?: return false
    return this.startsWith("file://", true) || isContentScheme()
}

fun String?.isAbsUrl() =
    this?.let {
        it.startsWith("http://", true) || it.startsWith("https://", true)
    } ?: false

fun String?.isDataUrl() =
    this?.let {
        dataUriRegex.matches(it)
    } ?: false

fun String?.isJson(): Boolean =
    this?.run {
        val str = this.trim()
        when {
            str.startsWith("{") && str.endsWith("}") -> true
            str.startsWith("[") && str.endsWith("]") -> true
            else -> false
        }
    } ?: false

fun String?.isJsonObject(): Boolean =
    this?.run {
        val str = this.trim()
        str.startsWith("{") && str.endsWith("}")
    } ?: false

fun String?.isJsonArray(): Boolean =
    this?.run {
        val str = this.trim()
        str.startsWith("[") && str.endsWith("]")
    } ?: false

fun String?.isXml(): Boolean =
    this?.run {
        val str = this.trim()
        str.startsWith("<") && str.endsWith(">")
    } ?: false

fun String?.isTrue(nullIsTrue: Boolean = false): Boolean {
    if (this.isNullOrBlank() || this == "null") {
        return nullIsTrue
    }
    return !this.trim().matches("(?i)^(false|no|not|0)$".toRegex())
}

fun String.isHex(): Boolean {
    return all {c ->
        c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'
    }
}

fun String.splitNotBlank(vararg delimiter: String, limit: Int = 0): Array<String> = run {
    this.split(*delimiter, limit = limit).map { it.trim() }.filterNot { it.isBlank() }
        .toTypedArray()
}

fun String.splitNotBlank(regex: Regex, limit: Int = 0): Array<String> = run {
    this.split(regex, limit).map { it.trim() }.filterNot { it.isBlank() }.toTypedArray()
}

/**
 * 字符串所占内存大小
 */
fun String?.memorySize(): Int {
    this ?: return 0
    return 40 + 2 * length
}

/**
 * 是否中文
 */
fun String.isChinese(): Boolean {
    val p = Pattern.compile("[\u4e00-\u9fa5]")
    val m = p.matcher(this)
    return m.find()
}

/**
 * 将字符串拆分为单个字符,包含emoji
 */
fun CharSequence.toStringArray(): Array<String> {
    var codePointIndex = 0
    return try {
        Array(codePointCount(this, 0, length)) {
            val start = codePointIndex
            codePointIndex = offsetByCodePoints(this, start, 1)
            substring(start, codePointIndex)
        }
    } catch (e: Exception) {
        split("").toTypedArray()
    }
}

fun String.escapeRegex(): String {
    return replace(AppPattern.regexCharRegex, "\\\\$0")
}

fun String.encodeURI(): String = EncoderUtils.percentEncode(
    this,
    Charsets.UTF_8,
    "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~!$&'()*+,/:;=?@"
)

private val WINDOWS_RESERVED_FILE_NAMES = setOf(
    "CON", "PRN", "AUX", "NUL",
    "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
    "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
)

private val INVISIBLE_CONTROL_CHAR_REGEX = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
private val LINE_WHITESPACE_REGEX = Regex(" *[\\r\\n\\t\\u2028\\u2029]+ *")

fun String.normalizeFileName(): String {
    return replace(AppPattern.fileNameRegex2, "_")
}

/**
 * 清洗单个文件名/目录名片段：删除不可见控制字符、换行制表符折叠为空格、非法可视标点映射为全角、去除首尾空白及 `.`、规避保留设备名并按 UTF-8 字节长度安全截断。
 */
fun String.sanitizeFileNameSegment(
    fallback: String = "book",
    maxUtf8Bytes: Int = 200
): String {
    val folded = replace(INVISIBLE_CONTROL_CHAR_REGEX, "")
        .replace(LINE_WHITESPACE_REGEX, " ")
    var cleaned = buildString(folded.length) {
        for (ch in folded) {
            append(mapIllegalFileNameChar(ch))
        }
    }.trim { it.isWhitespace() || it == '.' }
    if (cleaned.isEmpty()) return fallback
    if (cleaned.uppercase() in WINDOWS_RESERVED_FILE_NAMES) {
        cleaned += "_"
    }
    if (maxUtf8Bytes > 0) {
        cleaned = truncateUtf8Bytes(cleaned, maxUtf8Bytes)
            .trim { it.isWhitespace() || it == '.' }
        if (cleaned.isEmpty()) return fallback
        if (cleaned.uppercase() in WINDOWS_RESERVED_FILE_NAMES) {
            cleaned += "_"
        }
    }
    return cleaned
}

private fun mapIllegalFileNameChar(ch: Char): Char = when (ch) {
    ':' -> '\uFF1A'
    '?' -> '\uFF1F'
    '*' -> '\uFF0A'
    '"' -> '\uFF02'
    '<' -> '\uFF1C'
    '>' -> '\uFF1E'
    '|' -> '\uFF5C'
    '/' -> '\uFF0F'
    '\\' -> '\uFF3C'
    else -> ch
}

/**
 * 组合安全的导出文件名（不含路径分隔符，保证扩展名与长度安全）。
 */
fun buildSafeFileName(
    baseName: String,
    suffix: String,
    fallback: String = "book",
    maxBaseUtf8Bytes: Int = 200
): String {
    val safeBase = baseName.sanitizeFileNameSegment(fallback, maxBaseUtf8Bytes)
    val safeSuffix = suffix.trim()
        .trimStart('.')
        .normalizeFileName()
        .trim { it.isWhitespace() || it == '.' }
    return if (safeSuffix.isEmpty()) safeBase else "$safeBase.$safeSuffix"
}

private fun truncateUtf8Bytes(text: String, maxBytes: Int): String {
    if (maxBytes <= 0 || text.isEmpty()) return ""
    if (text.encodeToByteArray().size <= maxBytes) return text
    var byteCount = 0
    var index = 0
    while (index < text.length) {
        val ch = text[index]
        val charLen = if (ch.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) {
            2
        } else {
            1
        }
        val charBytes = text.substring(index, index + charLen).encodeToByteArray().size
        if (byteCount + charBytes > maxBytes) break
        byteCount += charBytes
        index += charLen
    }
    return text.substring(0, index)
}
