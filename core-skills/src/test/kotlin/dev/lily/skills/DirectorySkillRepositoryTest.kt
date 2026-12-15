package dev.lily.skills

import dev.lily.api.FlowStep
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class DirectorySkillRepositoryTest {
    private val tmp: File = Files.createTempDirectory("skills-test").toFile()

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private fun skill(root: File, folder: String, name: String = folder, description: String = "描述", flow: String? = null) {
        val dir = File(root, folder).apply { mkdirs() }
        File(dir, "SKILL.md").writeText("---\nname: $name\ndescription: $description\n---\n说明 $folder\n")
        if (flow != null) File(dir, "flow.yaml").writeText(flow)
    }

    private fun TestScope.repo(vararg roots: File) = DirectorySkillRepository(roots.toList(), StandardTestDispatcher(testScheduler))

    @Test
    fun loadsExamplesWithoutProblems() = runTest {
        val examples = File(
            System.getProperty("xiaoman.skills.examples")
                ?: File(System.getProperty("user.dir")).parentFile.resolve("skills/examples").path,
        )
        assertTrue(examples.isDirectory, "missing $examples")
        val result = DirectorySkillRepository(listOf(examples)).reload()
        assertEquals(emptyList(), result.problems)
        assertEquals(
            listOf(
                "ai-news-brief", "bedtime-wrap", "daily-quiz", "health-alarms", "meituan-takeout-order", "open-settings-wifi", "set-alarm",
                "takeout-reorder", "taobao-compare", "taxi-home", "today-plan", "train-ticket-order",
            ).sorted(),
            // 目录遍历顺序不稳，比集合而不是比顺序。
            result.skills.map { it.name }.sorted(),
        )
        val taxi = result.skills.single { it.name == "taxi-home" }
        assertEquals(listOf("确认呼叫"), taxi.confirmBefore)
        assertEquals(FlowStep.Deeplink("route"), taxi.flow?.steps?.first())
    }

    @Test
    fun laterRootsOverrideEarlierOnes() = runTest {
        val bundled = File(tmp, "bundled")
        val user = File(tmp, "user")
        skill(bundled, "taxi-home", description = "内置")
        skill(bundled, "open-settings-wifi")
        skill(user, "taxi-home", description = "用户")
        val repo = repo(bundled, user)
        assertEquals("用户", repo.get("taxi-home")?.description)
        assertEquals(listOf("open-settings-wifi", "taxi-home"), repo.list().map { it.name })
        assertTrue(repo.get("taxi-home")!!.source.startsWith(user.path))
    }

    @Test
    fun brokenUserSkillKeepsBundledOne() = runTest {
        val bundled = File(tmp, "bundled")
        val user = File(tmp, "user")
        skill(bundled, "taxi-home", description = "内置")
        skill(user, "taxi-home", flow = "steps:\n  - fly: away\n")
        val result = repo(bundled, user).reload()
        assertEquals("内置", result.skills.single().description)
        assertEquals(1, result.problems.size)
    }

    @Test
    fun oneBadSkillDoesNotBlockOthers() = runTest {
        skill(tmp, "good")
        skill(tmp, "bad-channel")
        File(tmp, "bad-channel/SKILL.md").writeText("---\nname: bad-channel\ndescription: d\nchannel: nope\n---\n")
        File(tmp, "no-skill-md").mkdirs()
        File(tmp, ".hidden").mkdirs()
        File(tmp, "README.txt").writeText("not a skill")
        val result = repo(tmp).reload()
        assertEquals(listOf("good"), result.skills.map { it.name })
        assertEquals(2, result.problems.size, result.problems.toString())
        assertTrue(result.problems.any { "unknown channel" in it.message && it.line == 4 })
        assertTrue(result.problems.any { it.message == "missing SKILL.md" })
    }

    @Test
    fun duplicateNamesInOneRoot() = runTest {
        skill(tmp, "taxi-home")
        skill(tmp, "taxi-copy", name = "taxi-home", description = "副本")
        val result = repo(tmp).reload()
        assertEquals("描述", result.skills.single().description)
        assertTrue(result.problems.any { "does not match folder name" in it.message })
        assertTrue(result.problems.any { "duplicate skill name 'taxi-home'" in it.message && it.source.endsWith("taxi-copy") })
    }

    @Test
    fun missingRootIsSkipped() = runTest {
        val result = repo(File(tmp, "nope")).reload()
        assertEquals(emptyList(), result.skills)
        assertEquals(emptyList(), result.problems)
    }

    @Test
    fun disabledSkillStaysVisibleToSettingsButHiddenFromAgent() = runTest {
        skill(tmp, "a")
        skill(tmp, "b")
        val repo = repo(tmp)
        repo.reload()
        val result = repo.setEnabled("a", false)
        assertEquals(listOf("a", "b"), result.skills.map { it.name })
        assertEquals(false, result.skills.single { it.name == "a" }.enabled)
        assertEquals(listOf("b"), repo.list().map { it.name })
        assertNull(repo.get("a"))
        assertNotNull(repo.get("b"))

        val reopened = repo(tmp)
        assertEquals(false, reopened.reload().skills.single { it.name == "a" }.enabled)
        assertEquals(listOf("b"), reopened.list().map { it.name })
        repo.setEnabled("a", true)
        assertNotNull(repo.get("a"))
    }

    @Test
    fun builtinTitleOverrideSurvivesReloadAndCannotDeleteBuiltin() = runTest {
        val bundled = File(tmp, "bundled")
        val user = File(tmp, "user")
        skill(bundled, "weather-check")
        val repo = repo(bundled, user)
        repo.reload()
        repo.renameTitle("weather-check", "查天气")
        assertEquals("查天气", repo.get("weather-check")?.displayTitle)
        val reopened = repo(bundled, user)
        assertEquals("查天气", reopened.reload().skills.single().displayTitle)
        assertFailsWith<IllegalArgumentException> { reopened.deleteUserSkill("weather-check") }
        assertTrue(File(bundled, "weather-check/SKILL.md").isFile)
    }

    @Test
    fun userSkillCanBeRenamedAndDeleted() = runTest {
        val bundled = File(tmp, "bundled")
        val user = File(tmp, "user")
        skill(bundled, "builtin")
        skill(user, "mine")
        val repo = repo(bundled, user)
        repo.reload()
        assertTrue(repo.isUserSkill(repo.get("mine")!!))
        assertFalse(repo.isUserSkill(repo.get("builtin")!!))

        repo.renameTitle("mine", "我的技能")
        assertEquals("我的技能", repo.get("mine")?.title)
        assertTrue(File(user, "mine/SKILL.md").readText().contains("title: \"我的技能\""))

        val remaining = repo.deleteUserSkill("mine")
        assertEquals(listOf("builtin"), remaining.skills.map { it.name })
        assertFalse(File(user, "mine").exists())
    }

    @Test
    fun loadsLazilyAndReloadPicksUpChanges() = runTest {
        skill(tmp, "a")
        val repo = repo(tmp)
        val lists = (1..5).map { async { repo.list() } }.awaitAll()
        assertTrue(lists.all { it.map { s -> s.name } == listOf("a") })
        skill(tmp, "b")
        assertNull(repo.get("b"), "no rescan before reload")
        repo.reload()
        assertNotNull(repo.get("b"))
    }
}
