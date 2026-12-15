package dev.lily.app.wellbeing

import java.io.Closeable
import java.io.File
import java.io.OutputStream

/**
 * 最小 ustar 写入器：只写普通文件，够生成可被 [DataImporter] 读回的完整备份。
 *
 * 路径超过 100 字节时按 ustar 的 prefix/name 拆开；再长就拒绝，不写半截归档。
 */
internal class TarWriter(private val out: OutputStream) : Closeable {

    fun addFile(file: File, name: String) {
        val clean = name.replace('\\', '/').trimStart('/')
        val (prefix, shortName) = splitName(clean)
        val header = ByteArray(BLOCK)
        putString(header, 0, 100, shortName)
        putOctal(header, 100, 8, 0b110100100) // 0644
        putOctal(header, 108, 8, 0)
        putOctal(header, 116, 8, 0)
        putOctal(header, 124, 12, file.length())
        putOctal(header, 136, 12, file.lastModified() / 1000)
        header.fill(' '.code.toByte(), 148, 156)
        header[156] = '0'.code.toByte() // regular file
        putString(header, 257, 6, "ustar\u0000")
        putString(header, 263, 2, "00")
        putString(header, 265, 32, "lily")
        putString(header, 297, 32, "lily")
        putString(header, 345, 155, prefix)
        putChecksum(header)

        out.write(header)
        file.inputStream().use { input -> input.copyTo(out) }
        val remainder = (file.length() % BLOCK).toInt()
        if (remainder != 0) out.write(ByteArray(BLOCK - remainder))
    }

    private fun splitName(name: String): Pair<String, String> {
        if (name.length <= 100) return "" to name
        val splitAt = name.lastIndexOf('/', 155)
        require(splitAt > 0 && name.length - splitAt - 1 <= 100) { "备份内路径过长：$name" }
        return name.substring(0, splitAt) to name.substring(splitAt + 1)
    }

    private fun putString(dest: ByteArray, offset: Int, length: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= length) { "tar 字段过长：$value" }
        bytes.copyInto(dest, offset)
    }

    private fun putOctal(dest: ByteArray, offset: Int, length: Int, value: Long) {
        val text = value.toString(8).padStart(length - 1, '0')
        val bytes = text.toByteArray(Charsets.US_ASCII)
        require(bytes.size <= length - 1)
        bytes.copyInto(dest, offset)
        dest[offset + length - 1] = 0
    }

    private fun putChecksum(header: ByteArray) {
        val sum = header.sumOf { it.toInt() and 0xFF }
        val text = sum.toString(8).padStart(6, '0')
        text.toByteArray(Charsets.US_ASCII).copyInto(header, 148)
        header[154] = 0
        header[155] = ' '.code.toByte()
    }

    override fun close() {
        out.write(ByteArray(BLOCK * 2))
        out.flush()
    }

    private companion object {
        const val BLOCK = 512
    }
}
