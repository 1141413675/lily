package dev.lily.skills

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SkillImporterTest {
    private val tmp = File.createTempFile("skill-import-test", "").apply { delete(); mkdirs() }

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private val markdown = "---\nname: weather-check\ndescription: 查天气\n---\n按城市查询。\n"

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `imports markdown and normalizes folder by skill name`() {
        val userRoot = File(tmp, "skills")
        val result = SkillImporter.import(userRoot, "SKILL.md") {
            ByteArrayInputStream(markdown.toByteArray())
        }
        assertEquals("weather-check", result.name)
        assertTrue(File(userRoot, "weather-check/SKILL.md").isFile)
        assertEquals(markdown, File(userRoot, "weather-check/SKILL.md").readText())
    }

    @Test
    fun `imports one skill folder from zip and keeps resources`() {
        val archive = zip(
            "package/weather-check/SKILL.md" to markdown,
            "package/weather-check/notes.txt" to "附带资源",
        )
        val result = SkillImporter.import(File(tmp, "skills"), "weather.zip") {
            ByteArrayInputStream(archive)
        }
        assertEquals("weather-check", result.name)
        assertEquals("附带资源", File(result.folder, "notes.txt").readText())
    }

    @Test
    fun `does not overwrite existing skill`() {
        val root = File(tmp, "skills")
        SkillImporter.import(root, "SKILL.md") { ByteArrayInputStream(markdown.toByteArray()) }
        assertFailsWith<SkillImporter.ImportException> {
            SkillImporter.import(root, "SKILL.md") { ByteArrayInputStream(markdown.toByteArray()) }
        }
    }

    @Test
    fun `rejects zip path traversal`() {
        val archive = zip("../escape.txt" to "bad", "weather-check/SKILL.md" to markdown)
        assertFailsWith<SkillImporter.ImportException> {
            SkillImporter.import(File(tmp, "skills"), "bad.zip") { ByteArrayInputStream(archive) }
        }
    }

    @Test
    fun `rejects archive with multiple skill folders`() {
        val archive = zip(
            "a/SKILL.md" to markdown.replace("weather-check", "weather-a"),
            "b/SKILL.md" to markdown.replace("weather-check", "weather-b"),
        )
        assertFailsWith<SkillImporter.ImportException> {
            SkillImporter.import(File(tmp, "skills"), "two.zip") { ByteArrayInputStream(archive) }
        }
    }
}
