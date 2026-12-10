package dev.lily.app.world.store

import dev.lily.app.world.model.WORLD_SCHEMA_VERSION
import dev.lily.app.world.model.WorldJson
import dev.lily.app.world.model.WorldState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 世界存档。
 *
 * 两条底线：
 *  1. **原子写**：先写同目录 `.tmp`，fsync 之后再 rename 覆盖，断电最多丢最后一次改动，不会留半个文件；
 *  2. **不吞坏文件**：读不出来就把原文挪进 `world/corrupt/`，返回明确错误，
 *     绝不悄悄建成一个空世界——那会把玩家搭的东西当成「本来就没有」。
 *
 * [root] 是应用私有目录（真机上就是 `filesDir`），存档落在 `root/world/world.json`。
 */
class WorldStore(root: File) {

    val worldDir: File = File(root, "world")
    val worldFile: File = File(worldDir, "world.json")
    val corruptDir: File = File(worldDir, "corrupt")

    sealed interface LoadResult {
        data class Ok(val state: WorldState) : LoadResult

        /** 从没存过：调用方给不给初始世界由它自己定，这里不替它决定 */
        data object Absent : LoadResult

        /** 文件读不出来，已挪到 [quarantined]；[message] 给玩家看 */
        data class Corrupt(val quarantined: File?, val message: String) : LoadResult

        /** 存档来自更新的 App，不敢按当前规则解释 */
        data class NewerSchema(val found: Int, val supported: Int, val message: String) : LoadResult
    }

    sealed interface SaveResult {
        /** 写成功 */
        data object Saved : SaveResult

        /** 内容与盘上一模一样，没有重写 */
        data object Unchanged : SaveResult

        /** 盘上已经有更新/同号的快照，拒绝覆盖 */
        data class Stale(val storedRevision: Long) : SaveResult

        data class Failed(val message: String) : SaveResult
    }

    fun load(): LoadResult {
        if (!worldFile.isFile) return LoadResult.Absent
        val text = try {
            worldFile.readText()
        } catch (t: Throwable) {
            return LoadResult.Corrupt(null, "存档读不出来：${t.message ?: t::class.simpleName}")
        }
        if (text.isBlank()) {
            return LoadResult.Corrupt(quarantine("空文件"), "存档是空文件")
        }

        val schema = peekInt(text, "schemaVersion")
        if (schema != null && schema > WORLD_SCHEMA_VERSION) {
            return LoadResult.NewerSchema(
                schema, WORLD_SCHEMA_VERSION,
                "存档来自更新的版本（schemaVersion=$schema，本机支持 $WORLD_SCHEMA_VERSION），先升级 App 再进世界",
            )
        }

        return try {
            LoadResult.Ok(WorldJson.decode(text))
        } catch (t: Throwable) {
            // 注意：这里不返回空世界
            LoadResult.Corrupt(quarantine("解析失败"), "存档损坏：${t.message ?: t::class.simpleName}")
        }
    }

    fun save(state: WorldState): SaveResult {
        if (state.schemaVersion > WORLD_SCHEMA_VERSION) {
            return SaveResult.Failed("状态版本 ${state.schemaVersion} 高于本机支持的 $WORLD_SCHEMA_VERSION")
        }
        val text = WorldJson.encode(state)

        if (worldFile.isFile) {
            val existing = runCatching { worldFile.readText() }.getOrNull()
            val storedRevision = existing?.let { peekLong(it, "revision") }
            if (existing != null && text == existing) return SaveResult.Unchanged
            if (storedRevision != null && state.revision <= storedRevision) {
                return SaveResult.Stale(storedRevision)
            }
        }

        return try {
            worldDir.mkdirs()
            val tmp = File(worldDir, "world.json.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            Files.move(
                tmp.toPath(),
                worldFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            SaveResult.Saved
        } catch (t: Throwable) {
            File(worldDir, "world.json.tmp").delete()
            SaveResult.Failed("写存档失败：${t.message ?: t::class.simpleName}")
        }
    }

    /** 只在玩家明确选了「重新开始」时才该调它 */
    fun reset() {
        worldFile.delete()
    }

    /** 把坏文件挪进隔离目录，保留原文，文件名带上时间戳与原因 */
    private fun quarantine(reason: String): File? {
        corruptDir.mkdirs()
        val stamp = System.currentTimeMillis()
        val target = File(corruptDir, "world-$stamp-${reason.replace(' ', '_')}.json")
        return try {
            worldFile.copyTo(target, overwrite = true)
            worldFile.delete()
            target
        } catch (t: Throwable) {
            null
        }
    }

    private fun peekInt(text: String, key: String): Int? =
        runCatching {
            Json.parseToJsonElement(text).jsonObject[key]?.jsonPrimitive?.intOrNull
        }.getOrNull()

    private fun peekLong(text: String, key: String): Long? =
        runCatching {
            Json.parseToJsonElement(text).jsonObject[key]?.jsonPrimitive?.longOrNull
        }.getOrNull()
}