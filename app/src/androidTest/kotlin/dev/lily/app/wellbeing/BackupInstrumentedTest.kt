package dev.lily.app.wellbeing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupInstrumentedTest {

    @Test
    fun encryptedBackupCanBeInspectedWithPassword() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val password = "test1234".toCharArray()
        val exported = DataExporter.exportBackup(context, password)
        try {
            assertTrue(exported.file.name.endsWith(".enc"))
            assertTrue(BackupCrypto.isEncrypted(exported.file))
            val preview = DataImporter.inspect(
                DataImporter.Targets.of(context),
                exported.file,
                exported.file.name,
                password,
            )
            assertEquals(DataImporter.Source.TAR, preview.source)
            DataImporter.cleanup(preview)
        } finally {
            exported.file.delete()
        }
    }
}
