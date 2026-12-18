package dev.lily.app.schedule

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * 回音的日程落盘：`<角色目录>/schedule/YYYY-MM-DD.json`，一天一份。
 *
 * 主角色在 `<files>/schedule`，其他角色在 `<files>/agents/<id>/schedule`——
 * 由调用方按现有角色目录布局给出 [dir]，这里只管读写。
 *
 * 生成失败也写一份 `status=failed` 的记录：当天就算生成过一次，重启后仍如实标为未知，
 * 不会一整天反复重试，也不会拿默认日程顶上。
 */
class DayPlanStore(private val dir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    /** 某一天的日程文件；测试与排障用。 */
    fun fileFor(date: LocalDate): File = File(dir, "$date.json")

    /** 读某一天；没有文件或读不出来都返回 null（视为还没生成）。 */
    @Synchronized
    fun read(date: LocalDate): DayPlan? = try {
        val file = fileFor(date)
        if (file.isFile) json.decodeFromString<DayPlan>(file.readText(Charsets.UTF_8)) else null
    } catch (e: Exception) {
        null
    }

    /** 写某一天；失败返回 false，不影响主流程（内存里仍会用这一份）。 */
    @Synchronized
    fun write(plan: DayPlan): Boolean = try {
        writeAtomic(fileFor(LocalDate.parse(plan.date)), json.encodeToString(plan))
        true
    } catch (e: Exception) {
        false
    }

    private fun writeAtomic(file: File, text: String) {
        val parent = file.parentFile ?: throw IOException("无法确定日程目录")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建日程目录")
        val temp = File.createTempFile(".${file.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }
}
