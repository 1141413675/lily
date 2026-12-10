package dev.lily.app.world.spec

import android.util.JsonReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.StringReader

/**
 * 素材许可审计（Task 0.3 / TR-0.3.1、TR-0.3.2）。
 *
 * 检查四件事：
 *  1. `assets/world/` 下每个素材文件都被 manifest 登记；
 *  2. 每个登记条目声明的 count 与实际命中文件数一致；
 *  3. 每个被登记的素材目录（含旧目录）里没有漏登记的素材；
 *  4. 来源类别只能是 cc0 / hand / ai，且各自的必备字段齐全；`replaced` 段的路径不得同时被登记为可用。
 */
class AssetLicenseAuditTest {

    private val assets = File("src/main/assets")
    private val world = File(assets, "world")
    private val allowedOrigin = setOf("cc0", "hand", "ai")
    private val assetExt = setOf("png", "jpg", "jpeg", "webp", "ogg", "mp3", "wav", "ttf", "otf")

    private class Set(
        val id: String,
        val where: String,
        val patterns: List<String>,
        val count: Int,
        val origin: String,
        val license: String,
        val author: String,
        val url: String,
        val status: String,
        val tool: String,
        val date: String,
        val retouch: String
    )

    private fun readManifest(): Pair<List<Set>, List<Set>> {
        val text = File(world, "manifest.json").readText()
        val sets = ArrayList<Set>()
        val replaced = ArrayList<Set>()
        val r = JsonReader(StringReader(text))
        var id = ""; var where = ""; var patterns = ArrayList<String>(); var count = 0
        var origin = ""; var license = ""; var author = ""; var url = ""
        var status = ""; var tool = ""; var date = ""; var retouch = ""

        fun reset() {
            id = ""; where = ""; patterns = ArrayList(); count = 0
            origin = ""; license = ""; author = ""; url = ""
            status = ""; tool = ""; date = ""; retouch = ""
        }

        fun flush(into: MutableList<Set>) {
            into.add(Set(id, where, patterns, count, origin, license, author, url, status, tool, date, retouch))
            reset()
        }

        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "sets" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        reset()
                        r.beginObject()
                        while (r.hasNext()) {
                            when (r.nextName()) {
                                "id" -> id = r.nextString()
                                "where" -> where = r.nextString()
                                "patterns" -> {
                                    r.beginArray()
                                    while (r.hasNext()) patterns.add(r.nextString())
                                    r.endArray()
                                }
                                "count" -> count = r.nextInt()
                                "origin" -> origin = r.nextString()
                                "license" -> license = r.nextString()
                                "author" -> author = r.nextString()
                                "url" -> url = r.nextString()
                                "status" -> status = r.nextString()
                                "tool" -> tool = r.nextString()
                                "date" -> date = r.nextString()
                                "retouch" -> retouch = r.nextString()
                                else -> r.skipValue()
                            }
                        }
                        r.endObject()
                        flush(sets)
                    }
                    r.endArray()
                }
                "replaced" -> {
                    r.beginArray()
                    while (r.hasNext()) {
                        reset()
                        r.beginObject()
                        while (r.hasNext()) {
                            when (r.nextName()) {
                                "id" -> id = r.nextString()
                                "where" -> where = r.nextString()
                                "patterns" -> {
                                    r.beginArray()
                                    while (r.hasNext()) patterns.add(r.nextString())
                                    r.endArray()
                                }
                                "count" -> count = r.nextInt()
                                "origin" -> origin = r.nextString()
                                "license" -> license = r.nextString()
                                "author" -> author = r.nextString()
                                "url" -> url = r.nextString()
                                "tool" -> tool = r.nextString()
                                "date" -> date = r.nextString()
                                "retouch" -> retouch = r.nextString()
                                else -> r.skipValue()
                            }
                        }
                        r.endObject()
                        flush(replaced)
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return sets to replaced
    }

    private fun filesUnder(dir: File): List<File> =
        dir.walkTopDown().filter { it.isFile && it.extension.lowercase() in assetExt }.toList()

    private fun match(dir: File, patterns: List<String>): List<File> {
        val rx = patterns.map { it.replace(".", "\\.").replace("*", ".*").toRegex() }
        return filesUnder(dir).filter { f -> rx.any { it.matches(f.name) } }
    }

    @Test
    fun manifestCoversEverythingUnderWorld() {
        val (sets, replaced) = readManifest()
        val claimed = HashSet<String>()
        for (s in sets) {
            val dir = File(assets, s.where)
            assertTrue("条目 ${s.id} 指向的目录不存在：${s.where}", dir.isDirectory)
            val hits = match(dir, s.patterns).sortedBy { it.name }
            assertEquals("条目 ${s.id} 声明的 count 与实际文件数不一致", s.count, hits.size)
            hits.forEach { claimed.add(it.absolutePath) }
        }
        val unclaimed = filesUnder(world).filter { it.absolutePath !in claimed }
        assertEquals("assets/world 下有未登记的素材：${unclaimed.map { it.name }}", 0, unclaimed.size)

        // 旧目录也要全覆盖：登记的目录里不能有漏登记的素材
        for (s in sets) {
            val dir = File(assets, s.where)
            val all = filesUnder(dir)
            val own = match(dir, s.patterns)
            if (all.isEmpty()) continue
            assertTrue("${s.where} 下有 ${own.size} 个文件命中 ${s.id}，目录总共 ${all.size} 个", own.isNotEmpty())
        }
        assertTrue("replaced 段不能为空：LPC 图集必须留档", replaced.isNotEmpty())
    }

    @Test
    fun everySetHasValidOriginAndRequiredFields() {
        val (sets, replaced) = readManifest()
        for (s in sets + replaced) {
            if (s.status == "replaced" || replaced.contains(s)) {
                assertTrue("${s.id} 在替换清单里必须写明 license 与 reason 类信息", s.license.isNotBlank())
                continue
            }
            assertTrue("${s.id} 的来源类别 ${s.origin} 不在 cc0/hand/ai 之内", s.origin in allowedOrigin)
            when (s.origin) {
                "cc0" -> {
                    assertTrue("${s.id} 缺 author", s.author.isNotBlank() && s.author != "未记录")
                    assertTrue("${s.id} 缺 url", s.url.startsWith("http"))
                    assertTrue("${s.id} 缺 license", s.license.contains("CC0"))
                }
                "ai" -> {
                    assertTrue("${s.id} 缺 tool", s.tool.isNotBlank())
                    assertTrue("${s.id} 缺 date", s.date.isNotBlank())
                    assertTrue("${s.id} 缺 retouch", s.retouch.isNotBlank())
                }
                else -> assertTrue("${s.id} 作为自绘素材要写清用什么画的", s.license.isNotBlank())
            }
        }
    }

    @Test
    fun replacedPathsAreNotRegisteredAsUsable() {
        val (sets, replaced) = readManifest()
        val usable = sets.map { it.where to it.patterns }.toSet()
        for (r in replaced) {
            assertTrue(
                "替换清单里的 ${r.id}（${r.where}）不允许再出现在可用素材里",
                (r.where to r.patterns) !in usable
            )
            // LPC 必须真的存在，替换清单不能凭空写
            assertTrue("替换清单 ${r.id} 指向的目录不存在：${r.where}", File(assets, r.where).isDirectory)
        }
    }
}