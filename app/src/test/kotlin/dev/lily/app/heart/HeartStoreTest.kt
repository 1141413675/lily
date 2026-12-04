package dev.lily.app.heart

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HeartStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun missingFileIsNotCorruption() {
        val store = HeartStore(File(tmp.root, "heart/state.json"))
        assertIs<HeartLoadResult.Missing>(store.load())
    }

    @Test
    fun savedStateReadsBack() {
        val store = HeartStore(File(tmp.root, "heart/state.json"))
        val state = HeartPersistedState(e = -3.5, lockUntil = 123L, lastAxis = "trust", updatedAt = 99L)
        assertTrue(store.save(state))
        val loaded = store.load()
        assertIs<HeartLoadResult.Loaded>(loaded)
        assertEquals(state, loaded.state)
    }

    @Test
    fun brokenFileIsReportedAsCorrupt() {
        val file = File(tmp.root, "heart/state.json")
        file.parentFile?.mkdirs()
        file.writeText("not json")
        assertIs<HeartLoadResult.Corrupt>(HeartStore(file).load())
    }

    @Test
    fun writingOverADirectoryFailsInsteadOfPretending() {
        val file = File(tmp.root, "heart/state.json").apply { mkdirs() }
        assertTrue(!HeartStore(file).save(HeartPersistedState(e = 1.0)))
    }
}
