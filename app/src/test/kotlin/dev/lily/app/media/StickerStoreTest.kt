package dev.lily.app.media

import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StickerStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun source(name: String = "cat.png"): File {
        val f = File(temp.root, name)
        f.writeBytes(byteArrayOf(1, 2, 3, 4))
        return f
    }

    /** 随包目录里的表情总数；测试不写死具体数字，素材扩量时只改 catalog。 */
    private fun catalogCount(): Int {
        val text = RuntimeEnvironment.getApplication().assets
            .open(StickerStore.CATALOG_ASSET).bufferedReader().use { it.readText() }
        return JSONObject(text).getJSONArray("stickers").length()
    }

    private fun hasChinese(text: String): Boolean = text.any { it in '\u4e00'..'\u9fff' }

    @Test fun addCopiesIntoLibraryAndStartsUnsorted() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val sticker = assertNotNull(store.add(source(), "一只很长的表情名字超过十个字", animated = true))
        assertTrue(File(sticker.file).isFile)
        assertEquals(10, sticker.name.length)
        assertEquals(listOf(StickerStore.UNSORTED), sticker.tags)
        assertTrue(sticker.animated)
        assertEquals(0, sticker.uses)
        assertEquals(1, store.stickers.value.size)
    }

    @Test fun usageAndTagsSurviveReload() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val sticker = assertNotNull(store.add(source(), "安抚", false))
        store.bumpUse(sticker.id)
        store.bumpUse(sticker.id)
        store.setTags(sticker.id, listOf("常用", "安抚"))

        val reopened = StickerStore(dir)
        val loaded = assertNotNull(reopened.stickers.value.firstOrNull { it.id == sticker.id })
        assertEquals(2, loaded.uses)
        assertEquals(listOf("常用", "安抚"), loaded.tags)
    }

    @Test fun emptyTagsFallBackToUnsorted() {
        val store = StickerStore(File(temp.root, "stickers"))
        val sticker = assertNotNull(store.add(source(), "x", false))
        store.setTags(sticker.id, emptyList())
        assertEquals(listOf(StickerStore.UNSORTED), store.stickers.value.single().tags)
    }

    @Test fun removeDeletesEntryAndFile() {
        val store = StickerStore(File(temp.root, "stickers"))
        val sticker = assertNotNull(store.add(source(), "x", false))
        val file = File(sticker.file)
        assertEquals(0, store.referenceCount(sticker.id))
        assertEquals(0, store.remove(sticker.id))
        assertTrue(store.stickers.value.isEmpty())
        assertFalse(file.exists())
    }

    @Test fun removeKeepsFileWhenChatsStillReferenceItAndReturnsCount() {
        val refs = mutableMapOf<String, Int>()
        val store = StickerStore(File(temp.root, "stickers")) { path -> refs[path] ?: 0 }
        val sticker = assertNotNull(store.add(source(), "x", false))
        refs[sticker.file] = 4

        assertEquals(4, store.referenceCount(sticker.id))
        assertEquals(4, store.remove(sticker.id))

        // 只摘索引，文件留着给聊天记录里的旧气泡用。
        assertTrue(store.stickers.value.isEmpty())
        assertTrue(File(sticker.file).isFile)
    }

    @Test fun removeKeepsFileWhenReferenceCountCannotBeRead() {
        val store = StickerStore(File(temp.root, "stickers")) { error("聊天记录读不了") }
        val sticker = assertNotNull(store.add(source(), "x", false))

        store.remove(sticker.id)

        // 算不出引用数时按仍被引用处理，绝不能误删。
        assertTrue(File(sticker.file).isFile)
    }

    @Test fun loadDropsEntriesWhoseFileIsGone() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val sticker = assertNotNull(store.add(source(), "x", false))
        File(sticker.file).delete()
        assertTrue(StickerStore(dir).stickers.value.isEmpty())
    }

    @Test fun bundledSeedAddsLicensedSetOnceAndKeepsImported() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val imported = assertNotNull(store.add(source("mine.png"), "我的", false))
        val assets = RuntimeEnvironment.getApplication().assets
        val expected = catalogCount()

        assertEquals(expected, store.seedBundled(assets))
        assertEquals(expected + 1, store.stickers.value.size)
        assertEquals(store.stickers.value.size, store.stickers.value.map { it.id }.distinct().size)
        // 全量内置表情：中文名、中文情绪/场景标签、分组名都齐全，文件确实落地。
        val bundled = store.stickers.value.filter { it.id != imported.id }
        assertTrue(bundled.all { File(it.file).isFile && File(it.file).length() > 0 })
        assertTrue(bundled.all { it.name != "表情" && hasChinese(it.name) })
        assertTrue(bundled.all { it.tags.isNotEmpty() && it.tags.all(::hasChinese) })
        assertTrue(store.groups.value.drop(1).all { hasChinese(it.name) })

        // 第二次、以及重新打开，都不会重复种入。
        assertEquals(0, store.seedBundled(assets))
        assertEquals(expected + 1, StickerStore(dir).stickers.value.size)
    }

    @Test fun deletedBundledStickerDoesNotComeBack() {
        val store = StickerStore(File(temp.root, "stickers"))
        val assets = RuntimeEnvironment.getApplication().assets
        store.seedBundled(assets)
        val id = store.stickers.value.first().id

        store.remove(id)
        store.seedBundled(assets)

        assertTrue(store.stickers.value.none { it.id == id })
    }

    @Test fun legacyBundledIdsMigrateWithoutDuplicates() {
        val dir = File(temp.root, "stickers")
        dir.mkdirs()
        val oldFile = File(dir, "st-fluent-happy.png").apply { writeBytes(byteArrayOf(1, 2)) }
        File(dir, "index.json").writeText(
            """
            {"stickers":[
              {"id":"st-fluent-happy","file":"${oldFile.absolutePath}","name":"开心","tags":["常用"],"animated":false,"uses":7}
            ]}
            """.trimIndent(),
        )

        val store = StickerStore(dir)
        assertEquals(catalogCount() - 1, store.seedBundled(RuntimeEnvironment.getApplication().assets))

        val migrated = store.stickers.value.filter { it.id == "st-fluent-happy" }
        assertEquals(1, migrated.size, "旧 id 不能被新目录再种一遍")
        assertEquals(oldFile.absolutePath, migrated.single().file, "聊天记录引用的文件路径不能换")
        assertEquals(7, migrated.single().uses)
        assertTrue(migrated.single().groupId != StickerStore.DEFAULT_GROUP_ID, "旧内置表情要迁到新的中文分组")
        assertTrue(hasChinese(migrated.single().name))
    }

    @Test fun migrationMovesLegacyBuiltInGroupsAndKeepsCustomGroups() {
        val dir = File(temp.root, "stickers")
        dir.mkdirs()
        val happyFile = File(dir, "st-fluent-happy.png").apply { writeBytes(byteArrayOf(1, 2)) }
        val medalFile = File(dir, "st-fluent-1f947.png").apply { writeBytes(byteArrayOf(3, 4)) }
        File(dir, "index.json").writeText(
            """
            {"groups":[
              {"id":"grp-fluent-sad","name":"难过"},
              {"id":"grp-mine","name":"我的收藏"},
              {"id":"grp-fluent-joy","name":"开心"}
            ],"stickers":[
              {"id":"st-fluent-happy","file":"${happyFile.absolutePath}","name":"开心","tags":["常用"],"animated":false,"uses":7,"groupId":"grp-fluent-sad"},
              {"id":"st-fluent-1f947","file":"${medalFile.absolutePath}","name":"奖牌","tags":["厉害"],"animated":false,"uses":4,"groupId":"grp-mine"}
            ]}
            """.trimIndent(),
        )
        val store = StickerStore(dir)

        assertEquals(catalogCount() - 2, store.seedBundled(RuntimeEnvironment.getApplication().assets))

        val happy = store.stickers.value.first { it.id == "st-fluent-happy" }
        val medal = store.stickers.value.first { it.id == "st-fluent-1f947" }
        assertEquals(happyFile.absolutePath, happy.file)
        assertEquals(7, happy.uses)
        assertEquals("开心", happy.name)
        assertTrue(happy.groupId.startsWith(StickerStore.OFFICIAL_GROUP_PREFIX))
        // 旧情绪组名变成标签，联想不丢。
        assertTrue("难过" in happy.tags)
        // 用户自己建组、以及被用户挪进自建组的内置表情都不动。
        assertTrue(store.groups.value.any { it.id == "grp-mine" && it.name == "我的收藏" })
        assertEquals("grp-mine", medal.groupId)
        assertEquals(4, medal.uses)
        // 只有内置表情的旧情绪组已移除；不重复种入。
        assertFalse(store.groups.value.any { it.id in setOf("grp-fluent-sad", "grp-fluent-joy") })
        assertEquals(store.stickers.value.size, store.stickers.value.map { it.id }.distinct().size)
        assertEquals(0, store.seedBundled(RuntimeEnvironment.getApplication().assets))
    }

    @Test fun tagsListPresetsFirst() {
        val store = StickerStore(File(temp.root, "stickers"))
        val a = assertNotNull(store.add(source("a.png"), "a", false))
        val b = assertNotNull(store.add(source("b.png"), "b", false))
        store.setTags(a.id, listOf("晚安", "自定义"))
        store.setTags(b.id, listOf("常用"))
        assertEquals(listOf("常用", "晚安", "自定义"), store.tags())
    }

    @Test fun bundledStickersUseNineOfficialUnicodeGroups() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        store.seedBundled(RuntimeEnvironment.getApplication().assets)

        assertEquals(catalogCount(), store.stickers.value.size)
        // 默认组永远保留且排在第一个；后面是 9 个 Unicode 官方大组。
        assertEquals(StickerStore.DEFAULT_GROUP_ID, store.groups.value.first().id)
        val top = store.groups.value.filter { it.official && it.parentId == null }
        assertEquals(
            listOf("笑脸与情感", "人物与身体", "动物与自然", "食物与饮料", "旅行与地点", "活动", "物品", "符号", "旗帜"),
            top.map { it.name },
        )
        val topIds = top.mapTo(HashSet()) { it.id }
        val byId = store.groups.value.associateBy { it.id }
        // 每个内置表情都落在某个官方子组里，子组挂在大组下。
        assertTrue(store.stickers.value.all { s ->
            val group = byId[s.groupId]
            group != null && group.official && group.parentId in topIds
        })
        assertTrue(store.groups.value.filter { it.official && it.parentId != null }.size >= 90)
        // 情绪词不再是分组。
        assertFalse(store.groups.value.any { it.name == "安抚" && !it.official })
        assertFalse(store.groups.value.any { it.name == "夸夸" && !it.official })
        // 重新打开仍是同一套分组，不会重复建组。
        assertEquals(store.groups.value, StickerStore(dir).groups.value)
    }

    @Test fun officialSubgroupsMatchUnicodeTestData() {
        val store = StickerStore(File(temp.root, "stickers"))
        store.seedBundled(RuntimeEnvironment.getApplication().assets)
        val byId = store.groups.value.associateBy { it.id }
        fun groupOf(stickerId: String) = byId.getValue(
            store.stickers.value.first { it.id == stickerId }.groupId,
        )

        assertEquals("笑脸", groupOf("st-fluent-1f600").name)
        assertEquals("笑脸与情感", byId.getValue(assertNotNull(groupOf("st-fluent-1f600").parentId)).name)
        assertEquals("担忧", groupOf("st-fluent-wronged").name)
        assertEquals("奖牌", groupOf("st-fluent-1f947").name)
        assertEquals("水果", groupOf("st-fluent-1f34e").name)
        assertEquals("空中交通", groupOf("st-fluent-1f6a1").name)
        assertEquals("旗子", groupOf("st-fluent-1f3f3-fe0f").name)
        assertEquals("旗帜", byId.getValue(assertNotNull(groupOf("st-fluent-1f3f3-fe0f").parentId)).name)
    }

    @Test fun typingEmotionWordsSuggestsRelevantStickers() {
        val store = StickerStore(File(temp.root, "stickers"))
        store.seedBundled(RuntimeEnvironment.getApplication().assets)

        // 情绪词只是标签：安抚、夸夸已经不在分组里，但输入时仍能命中。
        assertTrue(store.stickers.value.any { "安抚" in it.tags })
        assertTrue(store.stickers.value.any { "夸夸" in it.tags })
        assertTrue(store.suggest("安抚").isNotEmpty())
        assertTrue(store.suggest("夸夸").isNotEmpty())

        val sad = store.suggest("难过")
        assertTrue(sad.isNotEmpty(), "打「难过」应该出表情")
        assertTrue(sad.any { s -> s.name.contains("难过") || s.tags.any { it.contains("难过") } })
        // 打在句子里也能命中，不要求用户只打两个字。
        assertTrue(store.suggest("我今天有点难过").isNotEmpty())

        val praised = store.suggest("被夸")
        assertTrue(praised.isNotEmpty(), "打「被夸」应该出得意/害羞类表情")
        assertTrue(praised.any { "被夸" in it.tags || "夸夸" in it.tags || "得意" in it.tags })

        val hug = store.suggest("抱抱")
        assertTrue(hug.isNotEmpty())
        assertTrue(hug.first().name == "抱抱" || "抱抱" in hug.first().tags)

        assertTrue(store.suggest("").isEmpty())
    }

    @Test fun catalogNoteOnlyCarriesRelevantGroupsAndKeepsHardRules() {
        val store = StickerStore(File(temp.root, "stickers"))
        store.seedBundled(RuntimeEnvironment.getApplication().assets)

        val sad = store.catalogNote("我今天很难过")
        // 情绪词命中官方子组里的标签，标题带「大组 · 子组」。
        assertTrue(sad.contains("【笑脸与情感 · "), sad)
        assertTrue(sad.contains("表情包不能当图片用"))
        assertTrue(sad.contains("id 必须逐字照抄"))
        // 只递相关的几组，不是把上千条全塞进去。
        assertTrue(sad.length < 4_000)
        assertFalse(sad.contains("【旗帜"))

        val night = store.catalogNote("晚安")
        assertTrue(night.contains("【笑脸与情感 · "), night)
        assertTrue(night.contains("表情包不能当图片用"))
    }

    @Test fun catalogNoteRespectsGroupAndStickerCaps() {
        val store = StickerStore(File(temp.root, "stickers"))
        store.seedBundled(RuntimeEnvironment.getApplication().assets)

        val note = store.catalogNote("我今天很难过", maxGroups = 2, maxStickers = 8)
        val headers = note.lines().count { it.startsWith("【") }
        val stickers = note.lines().count { it.startsWith("- ") }
        assertTrue(headers in 1..2, "最多两组：$headers")
        assertTrue(stickers in 1..8, "最多 8 条：$stickers")
    }

    @Test fun legacyIndexWithoutGroupsMigratesToDefault() {
        val dir = File(temp.root, "stickers")
        dir.mkdirs()
        val first = File(dir, "old-1.png").apply { writeBytes(byteArrayOf(1, 2)) }
        val orphan = File(dir, "old-2.png").apply { writeBytes(byteArrayOf(3, 4)) }
        File(dir, "index.json").writeText(
            """
            {"stickers":[
              {"id":"st-old","file":"${first.absolutePath}","name":"旧表情","tags":["常用","开心"],"animated":false,"uses":3},
              {"id":"st-orphan","file":"${orphan.absolutePath}","name":"旧表情2","tags":[],"animated":false,"uses":0,"groupId":"grp-gone"}
            ]}
            """.trimIndent(),
        )

        val store = StickerStore(dir)

        assertEquals(2, store.stickers.value.size)
        assertTrue(store.stickers.value.all { it.groupId == StickerStore.DEFAULT_GROUP_ID })
        assertEquals(listOf(StickerStore.DEFAULT_GROUP_ID), store.groups.value.map { it.id })
        // 旧标签原样保留，空标签仍回落到「未分组」。
        assertEquals(listOf("常用", "开心"), store.stickers.value.first { it.id == "st-old" }.tags)
        assertEquals(listOf(StickerStore.UNSORTED), store.stickers.value.first { it.id == "st-orphan" }.tags)
    }

    @Test fun groupsKeepDefaultFirstAndRenameKeepsStickers() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val a = assertNotNull(store.add(source("a.png"), "a", false))
        val b = assertNotNull(store.add(source("b.png"), "b", false))
        val comfort = assertNotNull(store.createGroup("安抚"))
        val happy = assertNotNull(store.createGroup("开心"))
        // 重名不允许。
        assertNull(store.createGroup("开心"))

        assertTrue(store.setGroup(b.id, happy.id))
        assertEquals(listOf(StickerStore.DEFAULT_GROUP_ID, comfort.id, happy.id), store.groups.value.map { it.id })

        // 改名只改组名，不挪动组内表情。
        assertTrue(store.renameGroup(happy.id, "庆祝"))
        assertNull(store.createGroup("庆祝"))
        val reopened = StickerStore(dir)
        assertEquals("庆祝", reopened.groups.value.first { it.id == happy.id }.name)
        assertEquals(happy.id, reopened.stickers.value.first { it.id == b.id }.groupId)
        assertEquals(StickerStore.DEFAULT_GROUP_ID, reopened.stickers.value.first { it.id == a.id }.groupId)
    }

    @Test fun catalogListsStickersByGroupWithDefaultFirst() {
        val store = StickerStore(File(temp.root, "stickers"))
        val happy = assertNotNull(store.add(source("happy.png"), "开心", false))
        val comfort = assertNotNull(store.createGroup("安抚"))
        val hug = assertNotNull(store.add(source("hug.png"), "抱抱", false))
        assertTrue(store.setGroup(hug.id, comfort.id))

        val note = store.catalogNote()

        assertTrue(note.contains("【${StickerStore.DEFAULT_GROUP_NAME}】"))
        assertTrue(note.contains("【安抚】"))
        assertTrue(note.indexOf("【${StickerStore.DEFAULT_GROUP_NAME}】") < note.indexOf("【安抚】"))
        assertTrue(note.contains(happy.id))
        assertTrue(note.contains(hug.id))
        // 「不能替代图片」的硬规则必须一直留在目录里。
        assertTrue(note.contains("表情包不能当图片用"))
        assertTrue(note.contains("不能替代图片"))
    }

    @Test fun emptyLibraryHasNoCatalogNote() {
        assertEquals("", StickerStore(File(temp.root, "stickers")).catalogNote())
    }

    @Test fun deletingStickerKeepsGroupAndCanRebuild() {
        val dir = File(temp.root, "stickers")
        val store = StickerStore(dir)
        val night = assertNotNull(store.createGroup("晚安"))
        val first = assertNotNull(store.add(source("first.png"), "睡着", false))
        assertTrue(store.setGroup(first.id, night.id))

        store.remove(first.id)

        // 删表情不删组：组还在，只是暂时为空。
        assertTrue(StickerStore(dir).groups.value.any { it.id == night.id })
        assertTrue(store.sections().first { it.first.id == night.id }.second.isEmpty())

        // 重新导入后仍能放回同一个组。
        val again = assertNotNull(store.add(source("again.png"), "晚安", false))
        assertTrue(store.setGroup(again.id, night.id))
        assertEquals(night.id, store.stickers.value.single { it.id == again.id }.groupId)
        assertEquals(1, store.sections().first { it.first.id == night.id }.second.size)
    }
}
