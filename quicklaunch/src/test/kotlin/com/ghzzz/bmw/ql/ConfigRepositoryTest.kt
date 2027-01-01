package com.ghzzz.bmw.ql

import android.app.Application
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.storage.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ConfigRepositoryTest {
    private val target = Target("example/example.Main", setOf("d".repeat(64)), 1234)
    private val second = target.copy(component = "example/example.Second")

    private suspend fun withStore(app: Application, block: suspend (ConfigRepository) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try { block(ConfigRepository(app, scope)) }
        finally { scope.coroutineContext.job.cancelAndJoin() }
    }

    @Test fun codecRoundTripsAndRefusesInvalidDocuments() {
        val config = QuickConfig(items = listOf(target), preferred = target.component, material = Glass.SOFT)
        assertEquals(Snapshot.Valid(config), ConfigSerializer.decode(ConfigSerializer.encode(config)))
        assertEquals(Snapshot.Broken, ConfigSerializer.decode("{broken".toByteArray()))
        assertEquals(Snapshot.Newer(7), ConfigSerializer.decode("""{"schema":7}""".toByteArray()))
        assertEquals(Snapshot.Broken, ConfigSerializer.decode(ConfigSerializer.encode(config)
            .decodeToString().replace("4000", "-1").toByteArray()))
    }

    @Test fun longPressDefaultsOnForLegacyAndPersistsWithoutChangingOtherFields() = runBlocking {
        val config = QuickConfig(items = listOf(target), material = Glass.CLASSIC)
        val legacy = org.json.JSONObject(ConfigSerializer.encode(config).decodeToString()).apply {
            remove("panelLongPress")
        }.toString().toByteArray()
        assertEquals(Snapshot.Valid(config), ConfigSerializer.decode(legacy))
        val changed = config.copy(panelLongPress = false)
        assertEquals(Snapshot.Valid(changed), ConfigSerializer.decode(ConfigSerializer.encode(changed)))
        assertFalse(config.sameSettingsAs(changed))
        withStore(RuntimeEnvironment.getApplication()) { repo ->
            val old = repo.update(0) { config }
            val saved = repo.updateSettings(old) { it.copy(panelLongPress = false) }
            assertFalse(saved.panelLongPress)
            assertEquals(old.copy(revision = old.revision + 1, panelLongPress = false),saved)
            assertEquals(Snapshot.Valid(saved),repo.read())
        }
    }

    @Test fun boundedDecoderHandlesShortReadsAndTheOriginalSizeLimit() = runBlocking {
        val config = QuickConfig(items = listOf(target))
        val base = ConfigSerializer.encode(config)
        for (size in listOf(base.size, 4096, 4097, 8192, 131071, 131072)) {
            val stream = object : java.io.ByteArrayInputStream(base + ByteArray(size - base.size) { 32 }) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 113))
            }
            assertEquals(if (size == 131072) Snapshot.Broken else Snapshot.Valid(config),
                ConfigSerializer.readFrom(stream))
        }
    }

    @Test fun schemaOneWithoutSelectionIsReadableAndUnchangedUntilEdited() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        val legacy = """
            {"schema":1,"revision":26,"enabled":true,"items":[
              {"component":"example/example.Second","signers":["${"d".repeat(64)}"],"firstInstallTime":1234},
              {"component":"example/example.Main","signers":["${"d".repeat(64)}"],"firstInstallTime":1234}],
              "startPolicy":"LAST","preferred":"example/example.Main","lastLaunched":"example/example.Second",
              "crownReversed":true,"haptics":false,"idleMs":6000,"material":"SOFT","confirmMode":"TOUCH"}
        """.trimIndent()
        file.parentFile!!.mkdirs()
        file.writeText(legacy)
        val expected = QuickConfig(revision = 26, items = listOf(second, target),
            startPolicy = StartPolicy.LAST, preferred = target.component, lastLaunched = second.component,
            crownReversed = true, haptics = false, idleMs = 6000, material = Glass.SOFT, confirmMode = ConfirmMode.TOUCH)
        withStore(app) { repo ->
            assertEquals(Snapshot.Valid(expected), repo.read())
            repo.rememberSelection(target)
            assertEquals(legacy, file.readText())
            repo.updateSettings(expected) { it.copy(startPolicy = StartPolicy.POSITION) }
            repo.rememberSelection(target)
        }
        val restored = expected.copy(startPolicy = StartPolicy.POSITION, revision = 28, lastSelected = target.component)
        withStore(app) { repo -> assertEquals(Snapshot.Valid(restored), repo.read()) }
        val bad = org.json.JSONObject(file.readText()).put("lastSelected", "missing/missing.Main")
        assertEquals(Snapshot.Broken, ConfigSerializer.decode(bad.toString().toByteArray()))
    }

    @Test fun concurrentHistoryAndSettingsMergeWithoutLosingIdentityOrRevision() = runBlocking {
        withStore(RuntimeEnvironment.getApplication()) { repo ->
            val base = repo.update(0) { it.copy(items = listOf(target, second), startPolicy = StartPolicy.POSITION) }
            coroutineScope {
                launch(Dispatchers.IO) { repo.rememberSelection(second) }
                launch(Dispatchers.IO) { repo.remember(target) }
                launch(Dispatchers.IO) { repo.updateSettings(base) { it.copy(haptics = false) } }
            }
            val expected = base.copy(revision = 4, haptics = false,
                lastSelected = second.component, lastLaunched = target.component)
            assertEquals(Snapshot.Valid(expected), repo.read())
            repo.rememberSelection(second)
            repo.remember(target)
            repo.rememberSelection(target.copy(firstInstallTime = 9999))
            assertEquals(Snapshot.Valid(expected), repo.read())
            val stale = runCatching { repo.updateSettings(base) { it.copy(idleMs = 10000) } }
            assertTrue(stale.exceptionOrNull() is RevisionConflict)
            val removed = repo.updateSettings(expected) { it.remove(second.component) }
            repo.rememberSelection(second)
            assertNull(removed.lastSelected)
            assertEquals(Snapshot.Valid(removed), repo.read())
        }
    }

    @Test fun recoveryRestoresPositionAndKeepsDamagedFile() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        val saved = QuickConfig(revision = 3, items = listOf(target, second),
            startPolicy = StartPolicy.POSITION, lastSelected = second.component, lastLaunched = target.component)
        withStore(app) { repo ->
            repo.update(0) { it.copy(items = saved.items, startPolicy = StartPolicy.POSITION) }
            repo.rememberSelection(second)
            repo.remember(target)
            assertEquals(Snapshot.Valid(saved), repo.read())
            repo.updateSettings(saved) { it.copy(material = Glass.HIGH_CONTRAST) }
        }
        file.writeText("broken-position")
        withStore(app) { repo ->
            assertEquals(Snapshot.Broken, repo.read())
            repo.rememberSelection(target)
            assertEquals("broken-position", file.readText())
            val recovered = repo.recover(true)
            assertEquals(saved.copy(revision = 4), recovered)
            assertEquals(Snapshot.Valid(recovered), ConfigSerializer.decode(file.readBytes()))
            val evidence = file.parentFile!!.listFiles()!!.single { it.name.startsWith("unreadable-") }
            assertEquals("broken-position", evidence.readText())
        }
    }

    @Test fun newerSchemaSurvivesEditsHistoryAndBothRecoveryChoices() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        val newer = """{"schema":2,"startPolicy":"FUTURE","lastSelected":42}"""
        file.parentFile!!.mkdirs()
        file.writeText(newer)
        withStore(app) { repo ->
            assertEquals(Snapshot.Newer(2), repo.read())
            repo.rememberSelection(target)
            repo.remember(target)
            assertTrue(runCatching { repo.updateSettings(QuickConfig()) { it.add(target) } }.isFailure)
            for (useBackup in listOf(false, true)) assertTrue(runCatching { repo.recover(useBackup) }.isFailure)
            assertEquals(Snapshot.Newer(2), repo.read())
            assertEquals(newer, file.readText())
        }
    }

    @Test fun writesAreAtomicAndStaleDraftsCannotOverwrite() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo = ConfigRepository(app, scope)
            assertEquals(Snapshot.Valid(QuickConfig()), repo.read())
            val edited = repo.update(0) { it.add(target) }
            assertEquals(1L, edited.revision)
            assertTrue(runCatching { repo.update(0) { it.remove(target.component) } }.exceptionOrNull() is RevisionConflict)
            repo.remember(target)
            val saved = (repo.read() as Snapshot.Valid).value
            assertEquals(2L, saved.revision)
            assertEquals(target.component, saved.lastLaunched)
            val file = File(app.filesDir, "datastore/quick_launch.v1.json")
            assertEquals(Snapshot.Valid(saved), ConfigSerializer.decode(file.readBytes()))
        } finally { scope.coroutineContext.job.cancelAndJoin() }
    }

    @Test fun badDataLeavesEvidenceUntilUserRecovers() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        file.parentFile!!.mkdirs()
        file.writeText("partial")
        try {
            val repo = ConfigRepository(app, scope)
            assertEquals(Snapshot.Broken, repo.read())
            assertTrue(runCatching { repo.update(0) { it } }.isFailure)
            assertEquals("partial", file.readText())
            assertTrue(repo.recover(false).items.isEmpty())
            assertEquals("partial", file.parentFile!!.listFiles()!!.single { it.name.startsWith("unreadable-") }.readText())
        } finally { scope.coroutineContext.job.cancelAndJoin() }
    }
}
