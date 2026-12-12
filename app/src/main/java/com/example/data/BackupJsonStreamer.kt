package com.example.data

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.PushbackReader
import java.nio.charset.StandardCharsets

/**
 * 流式解析备份 JSON：便签逐条入库，图片 Base64 边读边解码落盘，避免整包进堆。
 */
object BackupJsonStreamer {

    private const val BATCH = 32

    suspend fun import(
        plainFile: File,
        context: Context,
        onNotesBatch: suspend (List<NoteEntity>) -> Unit
    ): Int {
        PushbackReader(
            BufferedReader(
                InputStreamReader(FileInputStream(plainFile), StandardCharsets.UTF_8),
                64 * 1024
            ),
            8
        ).use { r ->
            skipWs(r)
            val first = r.read()
            if (first < 0) throw IllegalArgumentException("备份内容为空")
            r.unread(first)
            return when (first.toChar()) {
                '{' -> importObject(r, context, onNotesBatch)
                '[' -> importLegacyArray(r, onNotesBatch)
                else -> throw IllegalArgumentException("无法识别备份格式")
            }
        }
    }

    private suspend fun importObject(
        r: PushbackReader,
        context: Context,
        onNotesBatch: suspend (List<NoteEntity>) -> Unit
    ): Int {
        expect(r, '{')
        var noteCount = 0
        var sawNotes = false
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                '}'.code -> {
                    r.read()
                    break
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            val key = readString(r)
            skipWs(r)
            expect(r, ':')
            skipWs(r)
            when (key) {
                "format" -> readString(r)
                "notes" -> {
                    sawNotes = true
                    noteCount = readNotesArray(r, onNotesBatch)
                }
                "images" -> readImagesObject(r, context)
                else -> skipValue(r)
            }
        }
        if (!sawNotes) throw IllegalArgumentException("备份缺少 notes 字段")
        return noteCount
    }

    private suspend fun importLegacyArray(
        r: PushbackReader,
        onNotesBatch: suspend (List<NoteEntity>) -> Unit
    ): Int {
        expect(r, '[')
        val batch = ArrayList<NoteEntity>(BATCH)
        var total = 0
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                ']'.code -> {
                    r.read()
                    break
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            batch.add(readNoteObject(r))
            if (batch.size >= BATCH) {
                onNotesBatch(batch.toList())
                total += batch.size
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) {
            onNotesBatch(batch.toList())
            total += batch.size
        }
        return total
    }

    private suspend fun readNotesArray(
        r: PushbackReader,
        onNotesBatch: suspend (List<NoteEntity>) -> Unit
    ): Int {
        expect(r, '[')
        val batch = ArrayList<NoteEntity>(BATCH)
        var total = 0
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                ']'.code -> {
                    r.read()
                    break
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            batch.add(readNoteObject(r))
            if (batch.size >= BATCH) {
                onNotesBatch(batch.toList())
                total += batch.size
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) {
            onNotesBatch(batch.toList())
            total += batch.size
        }
        return total
    }

    private fun readImagesObject(r: PushbackReader, context: Context) {
        expect(r, '{')
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                '}'.code -> {
                    r.read()
                    return
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            val fileId = readString(r)
            skipWs(r)
            expect(r, ':')
            skipWs(r)
            readImageItem(r, context, fileId)
        }
    }

    private fun readImageItem(r: PushbackReader, context: Context, fileId: String) {
        expect(r, '{')
        var fileName: String? = null
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                '}'.code -> {
                    r.read()
                    return
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            val key = readString(r)
            skipWs(r)
            expect(r, ':')
            skipWs(r)
            when (key) {
                "fileName" -> fileName = readString(r)
                "data" -> {
                    expect(r, '"')
                    NoteImageCache.saveBase64FromReader(context, fileId, fileName, r)
                }
                else -> skipValue(r)
            }
        }
    }

    private fun readNoteObject(r: PushbackReader): NoteEntity {
        expect(r, '{')
        var id = System.currentTimeMillis().toString()
        var snippet = ""
        var modifyDate = System.currentTimeMillis()
        var createDate = System.currentTimeMillis()
        var colorId = 0
        var subject = ""
        var alertDate = 0L
        var type = "note"
        var folderId = 0
        var themeId = 0
        var stickyTime = 0L
        var version = 0
        var deleteTime = 0L
        var alertTag = 0
        var tag = ""
        var status = "normal"
        var extraInfo = "{}"

        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                '}'.code -> {
                    r.read()
                    break
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            val key = readString(r)
            skipWs(r)
            expect(r, ':')
            skipWs(r)
            when (key) {
                "id" -> id = readString(r)
                "snippet" -> snippet = readString(r)
                "modifyDate" -> modifyDate = readNumber(r).toLong()
                "createDate" -> createDate = readNumber(r).toLong()
                "colorId" -> colorId = readNumber(r).toInt()
                "subject" -> subject = readString(r)
                "alertDate" -> alertDate = readNumber(r).toLong()
                "type" -> type = readString(r)
                "folderId" -> folderId = readNumber(r).toInt()
                "deleteTime" -> deleteTime = readNumber(r).toLong()
                "alertTag" -> alertTag = readNumber(r).toInt()
                "tag" -> tag = readString(r)
                "status" -> status = readString(r)
                "extraInfo" -> extraInfo = readString(r)
                "setting" -> {
                    expect(r, '{')
                    while (true) {
                        skipWs(r)
                        when (val c = peek(r)) {
                            -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                            '}'.code -> {
                                r.read()
                                break
                            }
                            ','.code -> {
                                r.read()
                                continue
                            }
                        }
                        val sk = readString(r)
                        skipWs(r)
                        expect(r, ':')
                        skipWs(r)
                        when (sk) {
                            "themeId" -> themeId = readNumber(r).toInt()
                            "stickyTime" -> stickyTime = readNumber(r).toLong()
                            "version" -> version = readNumber(r).toInt()
                            else -> skipValue(r)
                        }
                    }
                }
                else -> skipValue(r)
            }
        }

        return NoteEntity(
            id = id,
            snippet = snippet,
            modifyDate = modifyDate,
            colorId = colorId,
            subject = subject,
            alertDate = alertDate,
            type = type,
            folderId = folderId,
            themeId = themeId,
            stickyTime = stickyTime,
            version = version,
            deleteTime = deleteTime,
            alertTag = alertTag,
            tag = tag,
            createDate = createDate,
            status = status,
            extraInfo = extraInfo
        )
    }

    private fun skipValue(r: PushbackReader) {
        skipWs(r)
        when (val c = peek(r)) {
            '"'.code -> readString(r)
            '{'.code -> skipObject(r)
            '['.code -> skipArray(r)
            't'.code, 'f'.code, 'n'.code -> skipLiteral(r)
            else -> {
                if (c in '0'.code..'9'.code || c == '-'.code) readNumber(r)
                else throw IllegalArgumentException("备份 JSON 解析失败")
            }
        }
    }

    private fun skipObject(r: PushbackReader) {
        expect(r, '{')
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                '}'.code -> {
                    r.read()
                    return
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            readString(r)
            skipWs(r)
            expect(r, ':')
            skipValue(r)
        }
    }

    private fun skipArray(r: PushbackReader) {
        expect(r, '[')
        while (true) {
            skipWs(r)
            when (val c = peek(r)) {
                -1 -> throw IllegalArgumentException("备份 JSON 不完整")
                ']'.code -> {
                    r.read()
                    return
                }
                ','.code -> {
                    r.read()
                    continue
                }
            }
            skipValue(r)
        }
    }

    private fun skipLiteral(r: PushbackReader) {
        val c = r.read()
        val rest = when (c.toChar()) {
            't' -> "rue"
            'f' -> "alse"
            'n' -> "ull"
            else -> throw IllegalArgumentException("备份 JSON 解析失败")
        }
        for (ch in rest) {
            if (r.read().toChar() != ch) throw IllegalArgumentException("备份 JSON 解析失败")
        }
    }

    private fun readString(r: PushbackReader): String {
        expect(r, '"')
        val sb = StringBuilder()
        while (true) {
            val c = r.read()
            if (c < 0) throw IllegalArgumentException("备份 JSON 不完整")
            when (c) {
                '"'.code -> return sb.toString()
                '\\'.code -> {
                    val n = r.read()
                    if (n < 0) throw IllegalArgumentException("备份 JSON 不完整")
                    when (n.toChar()) {
                        '"', '\\', '/' -> sb.append(n.toChar())
                        'b' -> sb.append('\u0008')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            var code = 0
                            repeat(4) {
                                val h = r.read()
                                if (h < 0) throw IllegalArgumentException("备份 JSON 不完整")
                                code = (code shl 4) or hexValue(h.toChar())
                            }
                            sb.append(code.toChar())
                        }
                        else -> sb.append(n.toChar())
                    }
                }
                else -> sb.append(c.toChar())
            }
        }
    }

    private fun readNumber(r: PushbackReader): Double {
        skipWs(r)
        val sb = StringBuilder()
        while (true) {
            val c = peek(r)
            if (c < 0) break
            val ch = c.toChar()
            if (ch.isDigit() || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') {
                sb.append(ch)
                r.read()
            } else break
        }
        if (sb.isEmpty()) throw IllegalArgumentException("备份 JSON 解析失败")
        return sb.toString().toDouble()
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> throw IllegalArgumentException("备份 JSON 解析失败")
    }

    private fun skipWs(r: PushbackReader) {
        while (true) {
            val c = r.read()
            if (c < 0) return
            if (c != ' '.code && c != '\n'.code && c != '\r'.code && c != '\t'.code) {
                r.unread(c)
                return
            }
        }
    }

    private fun peek(r: PushbackReader): Int {
        val c = r.read()
        if (c >= 0) r.unread(c)
        return c
    }

    private fun expect(r: PushbackReader, expected: Char) {
        skipWs(r)
        val c = r.read()
        if (c != expected.code) {
            throw IllegalArgumentException("备份 JSON 解析失败，期望 '$expected'")
        }
    }
}
