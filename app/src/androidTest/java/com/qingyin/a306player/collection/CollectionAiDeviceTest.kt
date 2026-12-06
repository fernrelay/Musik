package com.qingyin.a306player.collection

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.musik.deepseek.AiAction
import com.musik.deepseek.AiFailure
import com.musik.deepseek.DeepSeekClient
import com.musik.deepseek.LibrarySong
import com.musik.deepseek.LocalCatalog
import com.musik.deepseek.OnlineSearchPage
import com.qingyin.a306player.ai.AiPreferences
import com.qingyin.a306player.ai.LocalMusicCatalog
import com.qingyin.a306player.automation.SleepTimer
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.data.MusicLibraryDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Default tests perform no network requests. Only a uniquely named test playlist is mutated.
 * liveAi=true explicitly permits DeepSeek + QQ search reads; its proposals are NEVER confirmed.
 * Assertions/status deliberately avoid printing songs, account identifiers, paths or credentials.
 */
class CollectionAiDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    /** Keep appContext wrapping intact: production LocalMusicCatalog uses applicationContext. */
    private class TestContext(base: Context) : ContextWrapper(base) {
        private val suffix = UUID.randomUUID().toString()
        private val settingsName = "collection-ai-settings-test-$suffix"
        private val emptyAccountName = "collection-ai-empty-account-test-$suffix"
        var hideAccount = false
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences(when {
                name == "musik-ai-settings" -> settingsName
                name == "qq-account-private" && hideAccount -> emptyAccountName
                else -> name
            }, mode)

        fun cleanup() {
            // Never clear the real AI settings, key vault, QQ preferences or databases.
            baseContext.deleteSharedPreferences(settingsName)
            baseContext.deleteSharedPreferences(emptyAccountName)
        }
    }

    private fun report(name: String, values: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$name $values\n") })
    }

    private suspend fun expectAiFailure(marker: String, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected the catalog guard to reject the operation")
        } catch (failure: AiFailure) {
            assertTrue("The expected catalog guard must reject the operation", failure.userMessage.contains(marker))
        } catch (_: Exception) {
            // A provider exception must not expose its message/response through test output.
            throw AssertionError("Unexpected failure instead of the catalog guard")
        }
    }

    /** Temporary file and in-memory local index; no real media or local index rows are changed. */
    private suspend fun withLocalFixture(block: suspend (TestContext, LocalMusicCatalog, LibrarySong) -> Unit) {
        val isolated = TestContext(context)
        val db = Room.inMemoryDatabaseBuilder(context, MusicLibraryDatabase::class.java).build()
        val file = File.createTempFile("collection-ai-test-", ".bin", context.cacheDir)
        try {
            file.writeBytes(byteArrayOf(0)) // Only descriptor readability is tested; no playback.
            val track = LocalTrackEntity(
                documentUri = Uri.fromFile(file).toString(), treeUri = "test-tree", documentId = "test-document",
                relativePath = "fixture.bin", fileName = "fixture.bin", extension = "bin",
                title = "AI test fixture", artist = "Test artist", album = "Test album", format = "flac",
                sampleRate = null, bitDepth = null, channels = null, bitrateKbps = null, durationMs = 1000L,
                musicId = null, lyricUri = null, sizeBytes = file.length(), lastModified = file.lastModified(),
                scanGeneration = 1L, readable = true, errorMessage = null,
            )
            db.localTrackDao().upsertAll(listOf(track))
            AiPreferences(isolated).consent = true
            val catalog = LocalMusicCatalog(isolated, dao = db.localTrackDao(), supportsActions = true)
            val song = catalog.search("", 0).songs.single()
            assertEquals(1, catalog.resolveSongs(listOf(song.id)).size)
            block(isolated, catalog, song)
        } finally {
            db.close()
            file.delete()
            isolated.cleanup()
        }
    }

    private suspend fun withOwnedPlaylist(block: suspend (MusicCollection, String) -> Unit) {
        val collection = MusicCollection(context)
        val name = "AI-test-${UUID.randomUUID()}"
        val beforeIds = collection.playlists().map { it.id }.toSet()
        assertTrue(collection.playlists().none { it.name == name })
        try { block(collection, name) }
        finally {
            withContext(NonCancellable + Dispatchers.IO) {
                // Identify only this test's unique name AND ids absent before the test.
                // Also handles a confirmed create that committed before a later assertion failed.
                val owned = collection.playlists().filter { it.name == name && it.id !in beforeIds }
                owned.forEach { collection.dao.deletePlaylist(it.id) }
                assertTrue("Test playlist cleanup must finish", collection.playlists().none { it.name == name && it.id !in beforeIds })
                assertTrue("Deleting the test playlist must cascade its entries", owned.all { collection.dao.entries(it.id).isEmpty() })
            }
        }
    }

    @Test fun confirmedActionCanSaveOneQqVersion() = runBlocking {
        val isolated = TestContext(context).apply { hideAccount = true }
        val vault = com.qingyin.a306player.qq.QqCredentialVault(isolated)
        val store = MusicCollection(isolated)
        val owner = 91919L
        val tag = UUID.randomUUID().toString().replace("-", "")
        val versions = (1..2).map { n ->
            CollectionSong.online(com.qingyin.qqmusic.QqSong(tag + n, n.toLong(), tag, "Fixture", "Version $n", 1000), owner)
        }
        val mids = versions.map { requireNotNull(it.online).mid }
        try {
            vault.save(com.qingyin.qqmusic.QqCredential(owner, owner.toString(), "fixture", "", 0))
            store.saveOnlineSongs(versions)
            val catalog = LocalMusicCatalog(isolated, includeOnline = true, supportsActions = true)
            val candidates = catalog.search(tag, 0).songs
            assertEquals(2, candidates.size)
            store.dao.unsaveAll(owner, mids)
            val selected = candidates.single { it.album == "Version 2" }
            val action = AiAction.SaveToLibrary(listOf(selected))
            AiPreferences(isolated).consent = true
            catalog.confirmCollectionAction(action)
            catalog.confirmCollectionAction(action)
            assertEquals(listOf(mids.last()), store.dao.saved().filter { it.account == owner && it.mid in mids }.map { it.mid })
            vault.clear()
            expectAiFailure("不可读") { catalog.confirmCollectionAction(action) }
        } finally {
            store.dao.unsaveAll(owner, mids)
            store.dao.forgetArrivals(versions.map { it.key })
            isolated.cleanup()
        }
    }

    @Test fun explicitConfirmationCreatesAndPopulatesOnlyTheTestPlaylist() = runBlocking {
        val originalConsent = AiPreferences(context).consent
        withLocalFixture { _, catalog, song ->
            withOwnedPlaylist { collection, name ->
                val savedBefore = collection.dao.saved()
                val proposal = AiAction.CreatePlaylist(name, emptyList())
                assertTrue("Constructing a proposal must not create a playlist", collection.playlists().none { it.name == name })

                catalog.confirmCollectionAction(proposal) // Explicit test confirmation, local DB only.
                val created = collection.playlists().filter { it.name == name }
                assertEquals(1, created.size)
                val id = created.single().id
                assertTrue(collection.dao.entries(id).isEmpty())
                val handle = catalog.playlists().single { it.name == name }
                val add = AiAction.AddToPlaylist(handle, listOf(song))
                assertTrue("Constructing an add proposal must not write entries", collection.dao.entries(id).isEmpty())
                catalog.confirmCollectionAction(add)
                val entries = collection.dao.entries(id)
                assertEquals(1, entries.size)
                val resolved = catalog.resolveSongs(listOf(song.id)).single()
                assertTrue("Confirmed entry must reference the resolved fixture", entries.single().song == resolved.key)
                assertTrue("Local confirmation must not save any online metadata", collection.dao.saved() == savedBefore)
                assertTrue("Real consent must remain unchanged", AiPreferences(context).consent == originalConsent)
                report("COLLECTION_AI_CONFIRM", "created=1 entries=${entries.size} onlineUnchanged=true consentUnchanged=true")
            }
        }
    }

    @Test fun confirmationRejectsUnseenDuplicateIdsAndRevokedIsolatedConsent() = runBlocking {
        val originalConsent = AiPreferences(context).consent
        withLocalFixture { isolated, catalog, song ->
            withOwnedPlaylist { collection, name ->
                val id = collection.createPlaylist(name) // Empty target owned only by this test.
                val handle = catalog.playlists().single { it.name == name }
                val savedBefore = collection.dao.saved()
                val unseen = song.copy(id = "unseen-${UUID.randomUUID()}")
                for (selection in listOf(listOf(unseen), listOf(song, unseen), listOf(song, song), List(11) { song })) {
                    expectAiFailure("范围") { catalog.confirmCollectionAction(AiAction.AddToPlaylist(handle, selection)) }
                    assertTrue("Rejected proposals must be atomic", collection.dao.entries(id).isEmpty())
                }
                expectAiFailure("歌单已失效") {
                    catalog.confirmCollectionAction(AiAction.AddToPlaylist(handle.copy(id = "unseen-playlist"), listOf(song)))
                }
                AiPreferences(isolated).consent = false
                expectAiFailure("共享已关闭") { catalog.confirmCollectionAction(AiAction.AddToPlaylist(handle, listOf(song))) }
                assertTrue(!catalog.supportsQqSearch)
                assertTrue(collection.dao.entries(id).isEmpty())
                assertTrue("Rejected operations must not save online metadata", collection.dao.saved() == savedBefore)
                assertTrue("Revocation is isolated from real preferences", AiPreferences(context).consent == originalConsent)
                report("COLLECTION_AI_GUARDS", "rejected=7 entries=0 onlineUnchanged=true consentUnchanged=true")
            }
        }
    }

}
