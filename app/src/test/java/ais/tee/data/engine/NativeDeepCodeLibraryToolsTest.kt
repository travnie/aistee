package ais.tee.data.engine

import ais.tee.data.model.DEFAULT_PROJECT_ID
import ais.tee.data.model.LocalProject
import ais.tee.data.model.NativeToolCall
import ais.tee.data.model.PROJECT_LIBRARY_VERSION
import ais.tee.data.model.ProjectLibraryArchive
import ais.tee.data.model.ProjectLibraryAsset
import ais.tee.data.model.BuiltInBenchTool
import ais.tee.data.model.CapabilityDecision
import ais.tee.data.preferences.BuiltInBenchPreferencesStore
import ais.tee.data.preferences.ProjectLibraryStore
import ais.tee.notifications.NativeChatNotificationVisibility
import ais.tee.security.QuickPrivacyModeStore
import android.app.Application
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NativeDeepCodeLibraryToolsTest {
    private lateinit var context: Application
    private lateinit var root: File
    private lateinit var preferences: BuiltInBenchPreferencesStore
    private var callId = 0
    private val json = Json { encodeDefaults = true }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        root = File(context.cacheDir, "deepcode-library-${UUID.randomUUID()}")
        preferences = BuiltInBenchPreferencesStore(context)
        preferences.saveEnabledTools(setOf(BuiltInBenchTool.DEEPCODE_LIBRARY))
        QuickPrivacyModeStore.get(context).setEnabled(false)
    }

    @After
    fun tearDown() {
        preferences.saveEnabledTools(emptySet())
        QuickPrivacyModeStore.get(context).setEnabled(false)
        root.deleteRecursively()
    }

    @Test
    fun definitionsRequireOptInScopeAndPrivacy() = runBlocking {
        preferences.saveEnabledTools(emptySet())
        assertTrue(tools().definitions().isEmpty())

        preferences.saveEnabledTools(setOf(BuiltInBenchTool.DEEPCODE_LIBRARY))
        assertEquals(
            listOf(LIBRARY_LIST_TOOL, LIBRARY_READ_TOOL, LIBRARY_SEARCH_TOOL),
            tools().definitions().map { it.name },
        )
        assertTrue(tools(scopeActive = { false }).definitions().isEmpty())

        QuickPrivacyModeStore.get(context).setEnabled(true)
        assertTrue(tools().definitions().isEmpty())
        val blocked = tools().executeWithReceipt(call(LIBRARY_LIST_TOOL))
        assertTrue(blocked.result.isError)
        assertEquals(CapabilityDecision.ASK, blocked.receipt.decision)
    }

    @Test
    fun scopeRevocationSurvivesPrivilegeRoundTrips() {
        val privacyTools = tools()
        assertTrue(privacyTools.isScopeActive())
        QuickPrivacyModeStore.get(context).setEnabled(true)
        QuickPrivacyModeStore.get(context).setEnabled(false)
        assertFalse(privacyTools.isScopeActive())

        val visibilityTools = tools()
        val originalVisibility = NativeChatNotificationVisibility.isAppVisible()
        try {
            NativeChatNotificationVisibility.setAppVisible(!originalVisibility)
            NativeChatNotificationVisibility.setAppVisible(originalVisibility)
            assertFalse(visibilityTools.isScopeActive())
        } finally {
            NativeChatNotificationVisibility.setAppVisible(originalVisibility)
        }

        val benchTools = tools()
        assertTrue(benchTools.isScopeActive())
        preferences.saveEnabledTools(emptySet())
        preferences.saveEnabledTools(setOf(BuiltInBenchTool.DEEPCODE_LIBRARY))
        assertFalse(benchTools.isScopeActive())
    }

    @Test
    fun listAndReadStayInsideProjectWithoutWritingIndex() = runBlocking {
        val inbox = fixture("inbox", DEFAULT_PROJECT_ID, "Inbox note", "inbox secret")
        val other = fixture("other", "other", "Other note", "other secret")
        seed(listOf(inbox, other))
        val before = indexFile().readBytes()
        val tools = tools()

        val listed = tools.executeWithReceipt(call(LIBRARY_LIST_TOOL))
        assertFalse(listed.result.isError)
        val listPayload = payload(listed.result.output)
        assertEquals(1, listPayload["total"]?.jsonPrimitive?.intOrNull)
        assertEquals(
            "inbox",
            listPayload["assets"]?.jsonArray?.single()?.jsonObject?.get("assetId")?.jsonPrimitive?.content,
        )
        assertFalse(listed.result.output.contains("inbox secret"))
        assertFalse(listed.result.output.contains("Other note"))
        assertTrue(tools.executeWithReceipt(call(LIBRARY_LIST_TOOL, buildJsonObject {
            put("assetId", "inbox")
        })).result.isError)

        val read = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "inbox")
            put("limit", 5)
        }))
        assertFalse(read.result.isError)
        assertEquals("inbox", payload(read.result.output)["text"]?.jsonPrimitive?.content)
        assertEquals(CapabilityDecision.ALLOW, read.receipt.decision)
        assertEquals("Selected project Library", read.receipt.inputScope)
        assertEquals("Current model turn", read.receipt.destination)

        val crossProject = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "other")
        }))
        assertTrue(crossProject.result.isError)
        assertFalse(crossProject.result.output.contains("other secret"))
        assertTrue(before.contentEquals(indexFile().readBytes()))
    }

    @Test
    fun readPagesRespectBoundsAndSurrogatePairs() = runBlocking {
        seed(listOf(fixture("emoji", DEFAULT_PROJECT_ID, "Emoji", "a😀b")))
        val tools = tools()

        val first = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("limit", 1)
        }))
        assertEquals("a", payload(first.result.output)["text"]?.jsonPrimitive?.content)
        assertEquals(1, payload(first.result.output)["nextOffset"]?.jsonPrimitive?.intOrNull)

        val emoji = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("offset", 1)
            put("limit", 1)
        }))
        assertEquals("😀", payload(emoji.result.output)["text"]?.jsonPrimitive?.content)
        assertEquals(3, payload(emoji.result.output)["nextOffset"]?.jsonPrimitive?.intOrNull)

        val last = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("offset", 3)
            put("limit", 1)
        }))
        assertEquals("b", payload(last.result.output)["text"]?.jsonPrimitive?.content)
        assertNull(payload(last.result.output)["nextOffset"])

        assertTrue(tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("offset", 2)
        })).result.isError)
        assertTrue(tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("limit", 0)
        })).result.isError)
        assertTrue(tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("offset", 99)
        })).result.isError)
        assertTrue(tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "emoji")
            put("query", "not-allowed")
        })).result.isError)
    }

    @Test
    fun searchReturnsOnlySelectedProjectExcerpts() = runBlocking {
        seed(
            listOf(
                fixture("title", DEFAULT_PROJECT_ID, "Needle title", "ordinary body", updatedAt = 3),
                fixture("body", DEFAULT_PROJECT_ID, "Body", "before needle after", updatedAt = 2),
                fixture("other", "other", "Needle other", "other needle secret", updatedAt = 4),
            ),
        )
        val before = indexFile().readBytes()
        val tools = tools()

        val found = tools.executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", "needle")
        }))
        assertFalse(found.result.isError)
        val result = payload(found.result.output)
        assertEquals(2, result["matchedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(2, result["results"]?.jsonArray?.size)
        assertFalse(found.result.output.contains("other needle secret"))
        assertFalse(found.result.output.contains("Needle other"))
        assertTrue(found.result.output.contains("before needle after"))

        assertTrue(tools.executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", " ")
        })).result.isError)
        assertTrue(tools.executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", "needle")
            put("assetId", "body")
        })).result.isError)
        assertTrue(before.contentEquals(indexFile().readBytes()))
    }

    @Test
    fun listAndSearchEnforceResultAndScanBounds() = runBlocking {
        val assets = (0 until 55).map { index ->
            fixture(
                id = "asset-$index",
                projectId = DEFAULT_PROJECT_ID,
                title = "Asset $index",
                text = if (index == 0) "unique" else "needle",
                updatedAt = index.toLong() + 1L,
            )
        }
        seed(assets)
        val tools = tools()

        val listed = payload(tools.executeWithReceipt(call(LIBRARY_LIST_TOOL)).result.output)
        assertEquals(55, listed["total"]?.jsonPrimitive?.intOrNull)
        assertEquals(MAX_LIBRARY_LIST_ASSETS, listed["assets"]?.jsonArray?.size)
        assertEquals(true, listed["truncated"]?.jsonPrimitive?.content?.toBoolean())

        val matched = payload(tools.executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", "needle")
        })).result.output)
        assertEquals(MAX_LIBRARY_SEARCH_RESULTS, matched["matchedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(true, matched["truncated"]?.jsonPrimitive?.content?.toBoolean())

        val scanned = payload(tools.executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", "unique")
        })).result.output)
        assertEquals(MAX_LIBRARY_SEARCH_SCAN_ASSETS, scanned["scannedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(0, scanned["matchedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(true, scanned["truncated"]?.jsonPrimitive?.content?.toBoolean())
    }

    @Test
    fun searchSkipsOversizedAssetsWithoutHidingSmallerMatches() = runBlocking {
        val small = fixture("small", DEFAULT_PROJECT_ID, "Small", "needle small", updatedAt = 1L)
        val large = fixture(
            id = "large",
            projectId = DEFAULT_PROJECT_ID,
            title = "Large",
            text = "a".repeat(MAX_LIBRARY_READ_ASSET_BYTES.toInt() + 1),
            updatedAt = 2L,
        )
        seed(listOf(small, large))

        val execution = tools().executeWithReceipt(call(LIBRARY_SEARCH_TOOL, buildJsonObject {
            put("query", "needle")
        }))

        assertFalse(execution.result.isError)
        val result = payload(execution.result.output)
        assertEquals(1, result["matchedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(2, result["scannedAssets"]?.jsonPrimitive?.intOrNull)
        assertEquals(small.sizeBytes.toLong(), result["scannedBytes"]?.jsonPrimitive?.content?.toLong())
        assertEquals("small", result["results"]?.jsonArray?.single()?.jsonObject?.get("assetId")?.jsonPrimitive?.content)
        assertEquals(true, result["truncated"]?.jsonPrimitive?.content?.toBoolean())
    }

    @Test
    fun disablingSwitchAfterDefinitionsBlocksExecution() = runBlocking {
        seed(listOf(fixture("private", DEFAULT_PROJECT_ID, "Private title", "private body")))
        val tools = tools()
        assertEquals(3, tools.definitions().size)
        preferences.saveEnabledTools(emptySet())

        val execution = tools.executeWithReceipt(call(LIBRARY_LIST_TOOL))

        assertTrue(execution.result.isError)
        assertFalse(execution.result.output.contains("Private title"))
        assertEquals(CapabilityDecision.DENY, execution.receipt.decision)
        assertEquals("Blocked", execution.receipt.outcome)
    }

    @Test
    fun revocationBeforeReadStopsExecution() = runBlocking {
        seed(listOf(fixture("private", DEFAULT_PROJECT_ID, "Private title", "private body")))
        var checks = 0
        val tools = tools(scopeActive = { ++checks == 1 })

        val failure = runCatching {
            tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
                put("assetId", "private")
            }))
        }.exceptionOrNull()

        assertTrue(failure is NativeToolScopeRevokedException)
        assertEquals(2, checks)
        assertFalse(failure?.message.orEmpty().contains("private body"))
    }

    @Test
    fun revocationAfterReadWithholdsContent() = runBlocking {
        seed(listOf(fixture("private", DEFAULT_PROJECT_ID, "Private title", "private body")))
        var checks = 0
        val tools = tools(scopeActive = { ++checks <= 2 })

        val execution = tools.executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "private")
        }))

        assertEquals(3, checks)
        assertTrue(execution.result.isError)
        assertFalse(execution.result.output.contains("private body"))
        assertFalse(execution.result.output.contains("Private title"))
        assertEquals("Result not shared", execution.receipt.outcome)
        assertEquals(CapabilityDecision.ASK, execution.receipt.decision)
    }

    @Test
    fun readOnlyStoreDoesNotMigrateLegacyIndex() {
        val directory = File(root, ProjectLibraryStore.DIRECTORY_NAME)
        val assets = File(directory, "assets").apply { mkdirs() }
        File(assets, "legacy.txt").writeText("legacy body")
        val legacy = """{"version":1,"projects":[{"id":"inbox","name":"Inbox","createdAtEpochMs":1,"updatedAtEpochMs":1}],"assets":[{"id":"legacy","projectId":"inbox","title":"Legacy","mediaType":"text/plain","fileName":"legacy.txt","sizeBytes":11,"createdAtEpochMs":1,"updatedAtEpochMs":1}]}"""
        val index = File(directory, "index.json").apply { writeText(legacy) }
        val store = ProjectLibraryStore(root)

        val archive = store.loadReadOnly(now = 2)
        assertEquals(PROJECT_LIBRARY_VERSION, archive.version)
        assertNull(archive.assets.single().contentSha256)
        assertEquals(legacy, index.readText())
        assertEquals(
            "legacy body",
            store.loadTextAssetReadOnly("legacy", projectId = DEFAULT_PROJECT_ID, now = 3)?.text,
        )
        assertEquals(legacy, index.readText())
    }

    @Test
    fun readOnlyStoreLeavesAtomicFileSidecarsUntouched() {
        seed(listOf(fixture("asset", DEFAULT_PROJECT_ID, "Asset", "body")))
        val base = indexFile()
        val backup = File(base.parentFile, "index.json.bak").apply { writeText("backup") }
        val new = File(base.parentFile, "index.json.new").apply { writeText("new") }
        val baseBefore = base.readBytes()
        val backupBefore = backup.readBytes()
        val newBefore = new.readBytes()

        val archive = ProjectLibraryStore(root).loadReadOnly(now = 2)

        assertEquals(listOf("asset"), archive.assets.map { it.id })
        assertTrue(baseBefore.contentEquals(base.readBytes()))
        assertTrue(backupBefore.contentEquals(backup.readBytes()))
        assertTrue(newBefore.contentEquals(new.readBytes()))
    }

    @Test
    fun readOnlyStoreFallsBackToBackupWithoutWriting() {
        seed(listOf(fixture("asset", DEFAULT_PROJECT_ID, "Asset", "body")))
        val base = indexFile()
        val backup = File(base.parentFile, "index.json.bak").apply { writeBytes(base.readBytes()) }
        val new = File(base.parentFile, "index.json.new").apply { writeText("new") }
        base.writeText("partial")
        val backupBefore = backup.readBytes()

        val archive = ProjectLibraryStore(root).loadReadOnly(now = 2)

        assertEquals(listOf("asset"), archive.assets.map { it.id })
        assertEquals("partial", base.readText())
        assertTrue(backupBefore.contentEquals(backup.readBytes()))
        assertEquals("new", new.readText())
    }

    @Test
    fun readOnlySnapshotDoesNotReloadIndex() {
        val original = fixture("asset", DEFAULT_PROJECT_ID, "Asset", "original")
        seed(listOf(original))
        val store = ProjectLibraryStore(root)
        val snapshot = store.loadReadOnly(now = 2)
        val updatedBytes = "updated body".encodeToByteArray()
        val updated = original.copy(
            fileName = "asset.r2.txt",
            sizeBytes = updatedBytes.size,
            updatedAtEpochMs = 3L,
            revision = 2L,
            contentSha256 = updatedBytes.sha256(),
        )
        File(root, "${ProjectLibraryStore.DIRECTORY_NAME}/assets/${updated.fileName}").writeBytes(updatedBytes)
        seed(listOf(updated))

        val loaded = store.loadTextAssetReadOnly(snapshot, "asset", DEFAULT_PROJECT_ID)

        assertEquals("original", loaded?.text)
        assertEquals(1L, loaded?.metadata?.revision)
    }

    @Test
    fun readRejectsLargeAssetBeforeDecoding() = runBlocking {
        val largeText = "a".repeat(MAX_LIBRARY_READ_ASSET_BYTES.toInt() + 1)
        seed(listOf(fixture("large", DEFAULT_PROJECT_ID, "Large", largeText)))

        val execution = tools().executeWithReceipt(call(LIBRARY_READ_TOOL, buildJsonObject {
            put("assetId", "large")
        }))

        assertTrue(execution.result.isError)
        assertTrue(execution.result.output.contains("too large"))
        assertFalse(execution.result.output.contains("\"text\""))
    }

    @Test
    fun readOnlyStoreSkipsCrossProjectRecovery() {
        val selected = fixture("selected", DEFAULT_PROJECT_ID, "Selected", "selected body")
        val previous = fixture("other", "other", "Other", "previous other body")
        val currentFile = File(root, "${ProjectLibraryStore.DIRECTORY_NAME}/assets/other.r2.txt")
        currentFile.writeText("current other body")
        val current = previous.copy(
            fileName = currentFile.name,
            sizeBytes = currentFile.length().toInt(),
            updatedAtEpochMs = 2L,
            revision = 2L,
            contentSha256 = currentFile.readBytes().sha256(),
        )
        assertTrue(currentFile.delete())
        seed(listOf(selected, current))
        val originalIndex = indexFile().readText()

        val archive = ProjectLibraryStore(root).loadReadOnly(now = 3)

        val other = archive.assets.single { it.id == "other" }
        assertEquals(2L, other.revision)
        assertEquals("other.r2.txt", other.fileName)
        assertEquals(originalIndex, indexFile().readText())
    }

    private fun tools(
        projectId: String = DEFAULT_PROJECT_ID,
        scopeActive: () -> Boolean = { true },
    ) = NativeDeepCodeLibraryTools(
        context = context,
        projectId = projectId,
        scopeActive = scopeActive,
        store = ProjectLibraryStore(root),
        preferences = preferences,
    )

    private fun call(name: String, arguments: JsonObject = buildJsonObject {}): NativeToolCall =
        NativeToolCall("call-${++callId}", name, arguments)

    private fun payload(output: String): JsonObject = Json.parseToJsonElement(output).jsonObject

    private fun indexFile(): File = File(root, "${ProjectLibraryStore.DIRECTORY_NAME}/index.json")

    private fun fixture(
        id: String,
        projectId: String,
        title: String,
        text: String,
        updatedAt: Long = 1L,
    ): ProjectLibraryAsset {
        val bytes = text.encodeToByteArray()
        val directory = File(root, "${ProjectLibraryStore.DIRECTORY_NAME}/assets").apply { mkdirs() }
        val fileName = "$id.txt"
        File(directory, fileName).writeBytes(bytes)
        return ProjectLibraryAsset(
            id = id,
            projectId = projectId,
            title = title,
            mediaType = "text/plain",
            fileName = fileName,
            sizeBytes = bytes.size,
            createdAtEpochMs = updatedAt,
            updatedAtEpochMs = updatedAt,
            revision = 1L,
            contentSha256 = bytes.sha256(),
        )
    }

    private fun seed(assets: List<ProjectLibraryAsset>) {
        val projects = listOf(
            LocalProject(DEFAULT_PROJECT_ID, "Inbox", 1L),
            LocalProject("other", "Other", 1L),
        )
        val directory = File(root, ProjectLibraryStore.DIRECTORY_NAME).apply { mkdirs() }
        File(directory, "index.json").writeText(
            json.encodeToString(ProjectLibraryArchive(projects = projects, assets = assets)),
        )
    }

    private fun ByteArray.sha256(): String =
        MessageDigest.getInstance("SHA-256")
            .digest(this)
            .joinToString(separator = "") { byte ->
                (byte.toInt() and 0xff).toString(16).padStart(2, '0')
            }
}
