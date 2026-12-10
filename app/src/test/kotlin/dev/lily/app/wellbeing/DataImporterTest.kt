package dev.lily.app.wellbeing

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 导入 / 叫恢复的底线：
 * 文本和二进制都要真正落地；损坏、缺失、重复导入不能把现有数据写坏；
 * 导入前有备份，失败能回滚。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataImporterTest {

    private class FakePrefs : PrefSink {
        val applied = linkedMapOf<String, Map<String, PrefValue>>()
        override fun replace(name: String, values: Map<String, PrefValue>): Boolean {
            applied[name] = values
            return true
        }
    }

    private class Targets2(
        val files: File,
        val external: File,
        val cache: File,
    ) {
        fun targets() = DataImporter.Targets(files, external, cache)
    }

    private fun targets(): Targets2 {
        val root = createTempDirectory("import").toFile()
        return Targets2(
            files = File(root, "files").apply { mkdirs() },
            external = File(root, "external").apply { mkdirs() },
            cache = File(root, "cache").apply { mkdirs() },
        )
    }

    // ---------------------------------------------------------------- JSON

    @Test
    fun `json round trip restores text and reports binaries it cannot carry`() {
        val target = targets()
        val source = createTempDirectory("export").toFile()
        val json = File(source, "lily-export.json")
        json.writeText(
            JSONObject()
                .put("app", "lily")
                .put("format", 1)
                .put("files", JSONArray().apply {
                    put(row("internal", "chat/primary.json", """[{"kind":"user","id":1,"text":"你好"}]"""))
                    put(row("external", "memory/relationship/profile.md", "她记得你。"))
                    put(JSONObject().put("scope", "internal").put("path", "images/a.png").put("binary", true).put("size", 10))
                    put(row("internal", "skills/bundled/SKILL.md", "不该被导入"))
                })
                .toString(),
        )

        val preview = DataImporter.inspect(target.targets(), json, "lily-export.json")
        assertEquals(DataImporter.Source.JSON, preview.source)
        assertEquals(2, preview.filesToWrite)
        assertEquals(1, preview.chatFiles)
        assertEquals(1, preview.chatMessages)
        assertEquals(1, preview.memoryCount)
        assertEquals(1, preview.skippedBinaries)
        assertEquals(1, preview.skippedEntries)
        assertTrue(preview.warnings.any { it.contains("图片/语音") })

        val prefs = FakePrefs()
        val result = DataImporter.restore(target.targets(), prefs, preview, DataImporter.Mode.MERGE)
        assertTrue(result.ok, result.error)
        assertEquals(2, result.written)
        assertTrue(File(target.files, "chat/primary.json").readText().contains("你好"))
        assertEquals("她记得你。", File(target.external, "memory/relationship/profile.md").readText())
        assertFalse(File(target.files, "images/a.png").exists())
        assertFalse(File(target.files, "skills/bundled/SKILL.md").exists())
        assertTrue(result.backup?.isFile == true)
    }

    private fun row(scope: String, path: String, text: String): JSONObject =
        JSONObject().put("scope", scope).put("path", path).put("text", text)

    @Test
    fun `corrupt json is rejected without touching anything`() {
        val target = targets()
        val old = File(target.files, "chat/primary.json").apply {
            parentFile?.mkdirs()
            writeText("[]")
        }
        val bad = File(createTempDirectory("bad").toFile(), "bad.json").apply { writeText("not json") }
        assertFailsWith<ImportException> {
            DataImporter.inspect(target.targets(), bad, "bad.json")
        }
        assertEquals("[]", old.readText())
    }

    // ---------------------------------------------------------------- tar

    @Test
    fun `tar round trip restores internal external binaries and preferences`() {
        val target = targets()
        File(target.files, "skills").mkdirs()
        File(target.external, "skills").mkdirs()
        val tar = File(createTempDirectory("tar").toFile(), "backup.tar.gz")
        writeTar(tar, gzip = true) {
            add("files/chat/primary.json", """[{"kind":"user","id":1,"text":"旧消息"}]""")
            add("files/chat/primary.memory.json", """{"history":[]}""")
            add("files/agent-directory.json", """[{"id":"primary"},{"id":"ab773980-00e4-4a25-bee9-b5dd637b3514"}]""")
            add("files/images/a.png", byteArrayOf(1, 2, 3, 4))
            add("files/agents/ab773980-00e4-4a25-bee9-b5dd637b3514/audio/a.mp3", byteArrayOf(9, 8, 7))
            add("files/memory/relationship/profile.md", "主角色记忆".toByteArray())
            add("files/agents/ab773980-00e4-4a25-bee9-b5dd637b3514/memory/relationship/profile.md", "第二角色记忆".toByteArray())
            add("files/skills/should-skip/SKILL.md", "技能不该导入".toByteArray())
            add(
                "shared_prefs/unread.xml",
                """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
                   <map><string name="primary">10</string><boolean name="dark" value="true" /></map>""".toByteArray(),
            )
            add("shared_prefs/settings-secrets.xml", "<map />".toByteArray())
        }

        val preview = DataImporter.inspect(target.targets(), tar, "backup.tar.gz")
        assertEquals(DataImporter.Source.TAR, preview.source)
        assertEquals(2, preview.memoryCount)
        assertEquals(listOf("unread"), preview.prefNames)
        assertTrue(preview.binaryFiles >= 2)
        assertTrue(preview.warnings.any { it.contains("settings-secrets") })

        val prefs = FakePrefs()
        val result = DataImporter.restore(target.targets(), prefs, preview, DataImporter.Mode.MERGE)
        assertTrue(result.ok, result.error)

        assertEquals("旧消息", File(target.files, "chat/primary.json").readText().let { JSONArray(it).getJSONObject(0).getString("text") })
        assertTrue(File(target.files, "chat/primary.memory.json").isFile)
        assertEquals(4, File(target.files, "images/a.png").length())
        assertEquals(3, File(target.files, "agents/ab773980-00e4-4a25-bee9-b5dd637b3514/audio/a.mp3").length())
        assertEquals("主角色记忆", File(target.external, "memory/relationship/profile.md").readText())
        assertEquals(
            "第二角色记忆",
            File(
                target.external,
                "agents/ab773980-00e4-4a25-bee9-b5dd637b3514/memory/relationship/profile.md",
            ).readText(),
        )
        assertFalse(File(target.files, "skills/should-skip/SKILL.md").exists())
        assertFalse(prefs.applied.containsKey("settings-secrets"))
        assertEquals(
            PrefValue.Str("10"),
            prefs.applied.getValue("unread")["primary"],
        )
        assertEquals(PrefValue.Flag(true), prefs.applied.getValue("unread")["dark"])
        assertEquals(1, result.prefsApplied)
    }

    @Test
    fun `corrupt tar fails cleanly`() {
        val target = targets()
        val bad = File(createTempDirectory("badtar").toFile(), "bad.tar.gz").apply {
            writeBytes(byteArrayOf(0x1f, 0x8b.toByte(), 1, 2, 3, 4, 5, 6, 7, 8))
        }
        assertFailsWith<ImportException> {
            DataImporter.inspect(target.targets(), bad, "bad.tar.gz")
        }
        assertTrue(target.files.listFiles().isNullOrEmpty())
    }

    @Test
    fun `missing entries are skipped and reported`() {
        val target = targets()
        val tar = File(createTempDirectory("partial").toFile(), "partial.tar")
        writeTar(tar, gzip = false) {
            add("files/chat/primary.json", "[]".toByteArray())
            add("files/traces/2026-12-05/x.jsonl", "不该恢复".toByteArray())
        }
        val preview = DataImporter.inspect(target.targets(), tar, "partial.tar")
        assertEquals(1, preview.filesToWrite)
        assertEquals(1, preview.skippedEntries)
        assertTrue(preview.warnings.any { it.contains("不在用户数据范围内") })
        val result = DataImporter.restore(target.targets(), FakePrefs(), preview, DataImporter.Mode.MERGE)
        assertTrue(result.ok, result.error)
        assertFalse(File(target.external, "traces").exists())
    }

    @Test
    fun `duplicate import is stable`() {
        val target = targets()
        val tar = File(createTempDirectory("dup").toFile(), "backup.tar")
        writeTar(tar, gzip = false) {
            add("files/chat/primary.json", """[{"id":1}]""".toByteArray())
            add("files/images/a.png", byteArrayOf(1, 2))
        }
        val first = DataImporter.inspect(target.targets(), tar, "backup.tar")
        assertEquals(0, first.conflicts)
        assertTrue(DataImporter.restore(target.targets(), FakePrefs(), first, DataImporter.Mode.MERGE).ok)

        val second = DataImporter.inspect(target.targets(), tar, "backup.tar")
        assertEquals(2, second.conflicts)
        val result = DataImporter.restore(target.targets(), FakePrefs(), second, DataImporter.Mode.MERGE)
        assertTrue(result.ok, result.error)
        assertEquals(2, result.overwritten)
        assertEquals("""[{"id":1}]""", File(target.files, "chat/primary.json").readText())
        assertEquals(2, File(target.files, "images/a.png").length())
    }

    @Test
    fun `replace mode removes old user data but keeps skills and configs`() {
        val target = targets()
        File(target.files, "chat/old.json").apply { parentFile?.mkdirs(); writeText("[]") }
        File(target.external, "memory/old.md").apply { parentFile?.mkdirs(); writeText("旧记忆") }
        File(target.files, "skills/keep/SKILL.md").apply { parentFile?.mkdirs(); writeText("保留") }
        File(target.external, "mcp.json").writeText("{}")

        val tar = File(createTempDirectory("replace").toFile(), "backup.tar")
        writeTar(tar, gzip = false) {
            add("files/chat/primary.json", "[]".toByteArray())
            add("files/memory/new.md", "新记忆".toByteArray())
        }
        val preview = DataImporter.inspect(target.targets(), tar, "backup.tar")
        val result = DataImporter.restore(target.targets(), FakePrefs(), preview, DataImporter.Mode.REPLACE)
        assertTrue(result.ok, result.error)
        assertFalse(File(target.files, "chat/old.json").exists())
        assertFalse(File(target.external, "memory/old.md").exists())
        assertEquals("新记忆", File(target.external, "memory/new.md").readText())
        assertTrue(File(target.files, "skills/keep/SKILL.md").isFile)
        assertTrue(File(target.external, "mcp.json").isFile)
        assertTrue(result.backup?.isFile == true)
    }

    @Test
    fun `truncated entry is dropped and earlier entries survive`() {
        val target = targets()
        val tar = File(createTempDirectory("trunc").toFile(), "truncated.tar")
        // 第二个文件只写一半：模拟设备断开。第一个文件必须完整恢复，第二个不落盘。
        writeRawTar(tar) {
            addEntry("files/chat/primary.json", "[]".toByteArray())
            addHeaderOnly("files/images/half.png", declaredSize = 100)
            output.write(ByteArray(40))
        }
        val preview = DataImporter.inspect(target.targets(), tar, "truncated.tar")
        assertTrue(preview.warnings.any { it.contains("尾部不完整") })
        assertEquals(1, preview.filesToWrite)
        val result = DataImporter.restore(target.targets(), FakePrefs(), preview, DataImporter.Mode.MERGE)
        assertTrue(result.ok, result.error)
        assertTrue(File(target.files, "chat/primary.json").isFile)
        assertFalse(File(target.files, "images/half.png").exists())
    }

    @Test
    fun `mid apply failure rolls back earlier writes`() {
        val target = targets()
        File(target.files, "chat/primary.json").apply {
            parentFile?.mkdirs()
            writeText("""[{"text":"旧内容"}]""")
        }
        // 目标位置是个目录，写入必然失败：用来模拟中途异常。
        File(target.files, "images/a.png").mkdirs()

        val tar = File(createTempDirectory("rollback").toFile(), "backup.tar")
        writeTar(tar, gzip = false) {
            add("files/chat/primary.json", """[{"text":"新内容"}]""".toByteArray())
            add("files/images/a.png", byteArrayOf(1, 2, 3))
        }
        val preview = DataImporter.inspect(target.targets(), tar, "backup.tar")
        val result = DataImporter.restore(target.targets(), FakePrefs(), preview, DataImporter.Mode.MERGE)

        assertFalse(result.ok)
        assertTrue(result.rolledBack)
        assertTrue(result.backup?.isFile == true)
        assertTrue(File(target.files, "chat/primary.json").readText().contains("旧内容"))
        assertFalse(File(target.files, "images/a.png").isFile)
    }

    @Test
    fun `large binary survives`() {
        val target = targets()
        val big = ByteArray(2 * 1024 * 1024) { (it % 251).toByte() }
        val tar = File(createTempDirectory("big").toFile(), "big.tar.gz")
        writeTar(tar, gzip = true) { add("files/audio/big.wav", big) }
        val preview = DataImporter.inspect(target.targets(), tar, "big.tar.gz")
        assertEquals(1, preview.binaryFiles)
        assertTrue(DataImporter.restore(target.targets(), FakePrefs(), preview, DataImporter.Mode.MERGE).ok)
        assertTrue(File(target.files, "audio/big.wav").readBytes().contentEquals(big))
    }

    @Test
    fun `unsafe path is rejected`() {
        val target = targets()
        val tar = File(createTempDirectory("evil").toFile(), "evil.tar")
        writeTar(tar, gzip = false) {
            add("files/../../evil.txt", "x".toByteArray())
        }
        assertFailsWith<ImportException> {
            DataImporter.inspect(target.targets(), tar, "evil.tar")
        }
        assertFalse(File(target.files.parentFile, "evil.txt").exists())
    }

    // ---------------------------------------------------------------- helpers

    private fun writeTar(file: File, gzip: Boolean, block: TarBuilder.() -> Unit) {
        file.outputStream().use { raw ->
            val output: OutputStream = if (gzip) GZIPOutputStream(raw) else raw
            output.use {
                val builder = TarBuilder(it)
                builder.block()
                builder.finish()
            }
        }
    }

    private fun writeRawTar(file: File, block: RawTarBuilder.() -> Unit) {
        file.outputStream().use { output ->
            RawTarBuilder(output).apply(block).finish()
        }
    }

    private class TarBuilder(private val output: OutputStream) {
        fun add(name: String, text: String) = add(name, text.toByteArray(Charsets.UTF_8))

        fun add(name: String, bytes: ByteArray) {
            writeHeader(output, name, bytes.size.toLong())
            output.write(bytes)
            output.write(ByteArray(padding(bytes.size.toLong())))
        }

        fun finish() {
            output.write(ByteArray(1024))
        }
    }

    private class RawTarBuilder(val output: OutputStream) {
        fun addEntry(name: String, bytes: ByteArray) {
            writeHeader(output, name, bytes.size.toLong())
            output.write(bytes)
            output.write(ByteArray(padding(bytes.size.toLong())))
        }

        fun addHeaderOnly(name: String, declaredSize: Long) {
            writeHeader(output, name, declaredSize)
        }

        fun finish() {
            // 故意不写结束块：测试的是半截条目，不是正常收尾。
        }
    }

    companion object {
        private fun padding(size: Long): Int = ((512 - (size % 512)) % 512).toInt()

        private fun writeHeader(output: OutputStream, name: String, size: Long) {
            val header = ByteArray(512)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            check(nameBytes.size <= 100) { "测试里的 tar 路径不能超过 100 字节：$name" }
            nameBytes.copyInto(header, 0)
            putOctal(header, 100, 8, 0b111101101) // 0755
            putOctal(header, 108, 8, 0)
            putOctal(header, 116, 8, 0)
            putOctal(header, 124, 12, size)
            putOctal(header, 136, 12, 0)
            header[156] = '0'.code.toByte()
            "ustar".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
            header[262] = 0
            header[263] = '0'.code.toByte()
            header[264] = '0'.code.toByte()
            for (i in 148..155) header[i] = ' '.code.toByte()
            val checksum = header.sumOf { it.toInt() and 0xff }
            putOctal(header, 148, 8, checksum.toLong())
            output.write(header)
        }

        private fun putOctal(header: ByteArray, offset: Int, length: Int, value: Long) {
            val text = java.lang.Long.toOctalString(value).padStart(length - 1, '0')
            text.take(length - 1).forEachIndexed { index, char ->
                header[offset + index] = char.code.toByte()
            }
            header[offset + length - 1] = 0
        }
    }
}
