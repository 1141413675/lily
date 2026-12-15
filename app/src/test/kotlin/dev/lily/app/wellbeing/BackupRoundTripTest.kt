package dev.lily.app.wellbeing

import android.content.Context
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 完整备份必须能被导入器原样认出来：格式一旦对不上，用户换机就恢复不了。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupRoundTripTest {

    private val context: Context = org.robolectric.RuntimeEnvironment.getApplication()
    private var preview: DataImporter.Preview? = null

    @After
    fun cleanup() {
        preview?.let { DataImporter.cleanup(it) }
    }

    @Test
    fun fullBackupIsReadableByImportPreview() {
        File(context.filesDir, "chat").apply { mkdirs() }
            .resolve("primary.json").writeText("[{\"text\":\"在吗\"}]")
        val external = context.getExternalFilesDir(null) ?: File(context.filesDir, "external")
        File(external, "memory").apply { mkdirs() }
            .resolve("people-me.md").writeText("# 关于他\n\n- 喜欢散步")

        val backup = DataExporter.exportBackup(context)
        assertTrue(backup.entries >= 2, "备份条目太少：${backup.entries}")
        assertTrue(backup.file.isFile && backup.file.length() > 0)

        val imported = DataImporter.inspect(
            DataImporter.Targets.of(context),
            backup.file,
            backup.file.name,
        )
        preview = imported
        assertTrue(imported.filesToWrite >= 2, "导入预览没有认出备份里的文件：${imported.filesToWrite}")
        assertTrue(imported.chatFiles >= 1, "聊天文件没有被识别")
    }

    @Test
    fun encryptedBackupNeedsTheRightPassword() {
        File(context.filesDir, "chat").apply { mkdirs() }
            .resolve("primary.json").writeText("[{\"text\":\"加密备份\"}]")

        val password = "backup-123456".toCharArray()
        val backup = DataExporter.exportBackup(context, password)
        assertTrue(backup.file.name.endsWith(".enc"))
        assertTrue(BackupCrypto.isEncrypted(backup.file))

        val without = assertFailsWith<ImportException> {
            DataImporter.inspect(DataImporter.Targets.of(context), backup.file, backup.file.name)
        }
        assertTrue(without.needsPassword)

        val wrong = assertFailsWith<ImportException> {
            DataImporter.inspect(
                DataImporter.Targets.of(context),
                backup.file,
                backup.file.name,
                "wrong-password".toCharArray(),
            )
        }
        assertTrue(wrong.needsPassword)

        val imported = DataImporter.inspect(
            DataImporter.Targets.of(context),
            backup.file,
            backup.file.name,
            password,
        )
        preview = imported
        assertTrue(imported.filesToWrite >= 1, "密码正确时没有认出备份内容")
    }
}
