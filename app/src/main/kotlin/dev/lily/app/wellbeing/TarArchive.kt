package dev.lily.app.wellbeing

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * 最小 tar 读取器：只认普通文件与目录，够读我们自己的原始备份。
 *
 * 为什么不引第三方包：备份格式只用到 ustar / GNU long name / PAX path 三种情况，
 * 自己读能把「gzip 尾部被截断」和「某个条目只写了一半」区分开——前者是设备断开时
 * 最后一个文件没传完，已经读完的条目仍然可信；后者必须整单失败，不能把半截文件写进应用。
 */
internal object TarArchive {

    data class Entry(
        val name: String,
        val directory: Boolean,
        val size: Long,
        val modifiedAt: Long,
    )

    data class ScanResult(
        val entries: Int,
        val truncated: Boolean,
    )

    /** 压缩包在中途断掉，但断在条目边界上：已读出的条目是完整的。 */
    private class BoundaryTruncation(cause: Throwable? = null) : IOException(cause)

    /** 某个普通文件只读到一半：丢掉这个不完整条目，保留它之前的完整条目。 */
    internal class TruncatedEntryException(name: String) : IOException("条目不完整：$name")

    /**
     * 顺序读一遍归档。消费者拿到的是被 size 限制的输入流；没读完的部分由这里负责丢掉。
     *
     * @throws ImportException 头部校验失败、路径不安全或某个文件只读到一半。
     */
    fun scan(file: File, consumer: (Entry, InputStream) -> Unit): ScanResult {
        FileInputStream(file).use { raw ->
            val buffered = BufferedInputStream(raw)
            val stream = if (isGzip(buffered)) GZIPInputStream(buffered, 64 * 1024) else buffered
            stream.use { input ->
                var count = 0
                var truncated = false
                var pendingLongName: String? = null
                var pendingPaxPath: String? = null
                val header = ByteArray(BLOCK)

                while (true) {
                    val read = try {
                        readHeader(input, header)
                    } catch (e: BoundaryTruncation) {
                        if (count == 0) throw ImportException("压缩包开头不完整，无法识别", e)
                        truncated = true
                        break
                    }
                    if (read == 0) break
                    if (header.all { it == 0.toByte() }) break
                    verifyChecksum(header)

                    val type = header[156].toInt().toChar()
                    val size = parseNumber(header, SIZE_OFFSET, 12)
                    val modifiedAt = parseNumber(header, MTIME_OFFSET, 12) * 1000L
                    var rawName = parseString(header, NAME_OFFSET, 100)
                    // ustar 的 prefix 字段：长路径被拆成 prefix + name。
                    if (parseString(header, MAGIC_OFFSET, 6).startsWith("ustar")) {
                        val prefix = parseString(header, PREFIX_OFFSET, 155)
                        if (prefix.isNotEmpty()) rawName = "$prefix/$rawName"
                    }

                    when (type) {
                        'L', 'K' -> {
                            val data = try {
                                readBlock(input, size)
                            } catch (e: IOException) {
                                truncated = true
                                break
                            }
                            if (type == 'L') pendingLongName = data.toString(Charsets.UTF_8).trimEnd('\u0000')
                        }

                        '1', '2', '3', '4', '6', '7' -> {
                            // 硬链接 / 符号链接 / 设备文件等：备份里不应该出现，也不跟着写。
                            skipBlock(input, size)
                        }

                        'x', 'g' -> {
                            val data = try {
                                readBlock(input, size)
                            } catch (e: IOException) {
                                truncated = true
                                break
                            }
                            if (type == 'x') pendingPaxPath = paxPath(data)
                        }

                        else -> {
                            var name = normalizePath(rawName)
                            pendingLongName?.let { name = normalizePath(it); pendingLongName = null }
                            pendingPaxPath?.let { name = normalizePath(it); pendingPaxPath = null }
                            val directory = type == '5' || name.endsWith("/")
                            val cleanName = name.trimEnd('/')
                            if (cleanName.isEmpty()) {
                                skipBlock(input, size)
                                continue
                            }
                            val entry = Entry(
                                name = cleanName,
                                directory = directory,
                                size = if (directory) 0L else size,
                                modifiedAt = modifiedAt,
                            )
                            if (!directory) {
                                val bounded = BoundedInputStream(input, size, cleanName)
                                try {
                                    consumer(entry, bounded)
                                    bounded.drain()
                                } catch (e: TruncatedEntryException) {
                                    // 这个文件只写了一半：它不会被消费方落盘，之前的条目仍然可信。
                                    truncated = true
                                    break
                                }
                            } else {
                                consumer(entry, ByteArrayInputStream(ByteArray(0)))
                            }
                            if (!skipPadding(input, size)) {
                                truncated = true
                                break
                            }
                            count++
                        }
                    }
                }
                return ScanResult(count, truncated)
            }
        }
    }

    private const val BLOCK = 512
    private const val NAME_OFFSET = 0
    private const val SIZE_OFFSET = 124
    private const val MTIME_OFFSET = 136
    private const val CHECKSUM_OFFSET = 148
    private const val TYPE_OFFSET = 156
    private const val MAGIC_OFFSET = 257
    private const val PREFIX_OFFSET = 345

    private fun isGzip(input: BufferedInputStream): Boolean {
        input.mark(2)
        val first = input.read()
        val second = input.read()
        input.reset()
        return first == 0x1f && second == 0x8b
    }

    /** 返回 0 表示正常结束；返回 512 表示拿到一整块头。 */
    private fun readHeader(input: InputStream, header: ByteArray): Int {
        val first = try {
            input.read()
        } catch (e: EOFException) {
            throw BoundaryTruncation(e)
        } catch (e: IOException) {
            throw ImportException("压缩包读取失败：${e.message ?: "I/O 错误"}", e)
        }
        if (first < 0) return 0
        header[0] = first.toByte()
        var offset = 1
        while (offset < BLOCK) {
            val n = try {
                input.read(header, offset, BLOCK - offset)
            } catch (e: EOFException) {
                throw BoundaryTruncation(e)
            } catch (e: IOException) {
                throw ImportException("压缩包读取失败：${e.message ?: "I/O 错误"}", e)
            }
            if (n <= 0) throw BoundaryTruncation()
            offset += n
        }
        return BLOCK
    }

    private fun verifyChecksum(header: ByteArray) {
        val expected = runCatching {
            parseNumber(header, CHECKSUM_OFFSET, 8)
        }.getOrElse { throw ImportException("tar 头部校验字段无法解析") }
        var sum = 0L
        for (i in header.indices) {
            val value = if (i in CHECKSUM_OFFSET until CHECKSUM_OFFSET + 8) ' '.code else header[i].toInt() and 0xff
            sum += value
        }
        if (sum != expected) {
            throw ImportException("tar 头部校验失败，压缩包可能已损坏")
        }
    }

    private fun parseNumber(bytes: ByteArray, offset: Int, length: Int): Long {
        if (bytes[offset].toInt() and 0x80 != 0) {
            // GNU base-256：最高位标记 + 大端整数。
            var value = (bytes[offset].toLong() and 0x7f)
            for (i in 1 until length) {
                value = (value shl 8) or (bytes[offset + i].toLong() and 0xff)
            }
            return value
        }
        val text = buildString {
            for (i in offset until offset + length) {
                val b = bytes[i].toInt() and 0xff
                if (b == 0 || b == 32) continue
                append(b.toChar())
            }
        }.trim()
        return if (text.isEmpty()) 0L else text.toLongOrNull(8)
            ?: throw ImportException("tar 数字字段无法解析：$text")
    }

    private fun parseString(bytes: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && bytes[end] != 0.toByte()) end++
        return bytes.copyOfRange(offset, end).toString(Charsets.UTF_8)
    }

    private fun normalizePath(raw: String): String {
        var value = raw.replace('\\', '/')
        while (value.startsWith("./")) value = value.removePrefix("./")
        value = value.trimStart('/')
        val parts = value.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) throw ImportException("压缩包里有不安全的路径：$raw")
        return parts.joinToString("/")
    }

    private fun readBlock(input: InputStream, size: Long): ByteArray {
        if (size < 0 || size > MAX_META_BYTES) throw ImportException("tar 元数据过大")
        val data = ByteArray(size.toInt())
        readFully(input, data, data.size)
        if (!skipPadding(input, size)) throw BoundaryTruncation()
        return data
    }

    private fun readFully(input: InputStream, buffer: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val n = input.read(buffer, offset, length - offset)
            if (n <= 0) throw EOFException()
            offset += n
        }
    }

    private fun skipBlock(input: InputStream, size: Long) {
        if (!skipExact(input, size) || !skipPadding(input, size)) throw BoundaryTruncation()
    }

    private fun skipPadding(input: InputStream, size: Long): Boolean {
        val padding = ((BLOCK - (size % BLOCK)) % BLOCK).toInt()
        return padding == 0 || skipExact(input, padding.toLong())
    }

    private fun skipExact(input: InputStream, count: Long): Boolean {
        var left = count
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (left > 0) {
            val n = try {
                input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            } catch (e: EOFException) {
                return false
            }
            if (n <= 0) return false
            left -= n
        }
        return true
    }

    /** PAX 扩展头：一行一条 `<长度> <key>=<value>\n`，只取 path。 */
    private fun paxPath(data: ByteArray): String? {
        val text = data.toString(Charsets.UTF_8)
        var index = 0
        while (index < text.length) {
            val space = text.indexOf(' ', index)
            if (space < 0) break
            val length = text.substring(index, space).toIntOrNull() ?: break
            if (length <= 0 || index + length > text.length) break
            val record = text.substring(space + 1, index + length).trimEnd('\n')
            if (record.startsWith("path=")) return record.removePrefix("path=")
            index += length
        }
        return null
    }

    private class BoundedInputStream(
        private val input: InputStream,
        private var remaining: Long,
        private val name: String,
    ) : InputStream() {

        override fun read(): Int {
            if (remaining <= 0) return -1
            val value = try {
                input.read()
            } catch (e: EOFException) {
                throw TruncatedEntryException(name)
            }
            if (value < 0) throw TruncatedEntryException(name)
            remaining--
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val want = minOf(len.toLong(), remaining).toInt()
            val n = try {
                input.read(b, off, want)
            } catch (e: EOFException) {
                throw TruncatedEntryException(name)
            }
            if (n < 0) throw TruncatedEntryException(name)
            remaining -= n
            return n
        }

        fun drain() {
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (read(buffer) >= 0) {
                // 丢弃剩余的条目内容；读不全说明归档在文件中途断掉。
            }
        }
    }

    private const val MAX_META_BYTES = 8L * 1024 * 1024
}
