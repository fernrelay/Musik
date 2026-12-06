package com.musik.deepseek

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AiActionsTest {
    private val song = LibrarySong("observed-qq", "夜曲 (Live)", "艺人", "现场", 200000, "qq")
    private val playlist = LibraryPlaylist("observed-list", "夜晚")
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun tool(name: String, args: String) = buildJsonObject {
        put("choices", buildJsonArray { add(buildJsonObject {
            put("finish_reason", "tool_calls")
            put("message", buildJsonObject {
                put("role", "assistant"); put("content", JsonNull)
                put("tool_calls", buildJsonArray { add(buildJsonObject {
                    put("id", "call-1"); put("type", "function")
                    put("function", buildJsonObject { put("name", name); put("arguments", args) })
                }) })
            })
        }) })
    }
    private fun finalAnswer() = json("""{"choices":[{"message":{"content":"{\"reply\":\"请确认操作\",\"recommendations\":[{\"id\":\"observed-qq\"},{\"id\":\"invented-mid\"}]}"}}]}""")
    private fun catalog(online: Boolean = true, actions: Boolean = true, sleep: Boolean = true) = object : LocalCatalog {
        override val supportsQqSearch = online
        override val supportsActions = actions
        override val supportsSleep = sleep
        override suspend fun overview() = LibraryOverview(0, emptyList())
        override suspend fun search(query: String, offset: Int) = LibraryPage(0, emptyList())
        override suspend fun searchQq(query: String, page: Int): OnlineSearchPage {
            assertEquals("夜曲", query); assertEquals(1, page)
            return OnlineSearchPage(listOf(song), false)
        }
        override suspend fun playlists() = listOf(playlist)
    }

    @Test fun flashLowBuildsAnEntireArtistPlaylistBeyondTheRecommendationLimit() = runBlocking {
        val songs = (1..84).map { LibrarySong("song-$it","曲目$it","门尼","专辑",1000) }
        val catalog = object : LocalCatalog by catalog(), ArtistPlaylistCatalog {
            override suspend fun artistSongs(artist: String): List<LibrarySong> {
                assertEquals("门尼", artist)
                return songs
            }
        }
        var calls = 0
        val client = DeepSeekClient(ChatTransport { _, body ->
            assertEquals("deepseek-flash",body.getValue("model").jsonPrimitive.content)
            assertEquals("enabled",body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            assertEquals("low",body.getValue("reasoning_effort").jsonPrimitive.content)
            if (++calls == 1) tool("propose_artist_playlist", """{"artist":"门尼","name":"门尼"}""") else finalAnswer()
        })
        val result = client.ask("fixture",DeepSeekClient.DEFAULT_MODEL,"在资料库找到门尼的所有歌，添加到新建播放列表",emptyList(),catalog)
        val action = result.actions.single() as AiAction.CreatePlaylist
        assertTrue(action.allByArtist)
        assertEquals(songs,action.songs)
    }

    @Test fun qqSearchAndPlaylistToolsReturnOnlyInertObservedProposals() = runBlocking {
        val transcript = listOf(tool("search_qq", """{"query":"夜曲","page":1}"""),
            tool("list_playlists", "{}"),
            tool("propose_add_to_playlist", """{"playlist_id":"observed-list","song_ids":["observed-qq"]}"""), finalAnswer())
        val requests = mutableListOf<JsonObject>()
        val answer = DeepSeekClient(ChatTransport { _, body -> requests += body; transcript[requests.lastIndex] })
            .ask("private-test-key", DeepSeekClient.DEFAULT_MODEL, "搜索夜曲并加入夜晚", emptyList(), catalog())
        assertEquals(listOf(song), answer.picks.map { it.song })
        assertEquals(1, answer.discarded)
        val proposal = answer.actions.single() as AiAction.AddToPlaylist
        assertEquals(playlist, proposal.playlist)
        assertEquals(listOf(song), proposal.songs)
        assertTrue(requests.last().toString().contains("awaiting_user_confirmation"))
        assertFalse(requests.joinToString().contains("private-test-key"))
    }

    @Test fun idsFromHistoryAndInventedPlaylistIdsAreRejectedBeforeProposal() = runBlocking {
        for (args in listOf("""{"playlist_id":"observed-list","song_ids":["observed-qq"]}""",
            """{"playlist_id":"invented-list","song_ids":["observed-qq"]}""")) {
            try {
                DeepSeekClient(ChatTransport { _, _ -> tool("propose_add_to_playlist", args) }).ask("unused",
                    DeepSeekClient.DEFAULT_MODEL, "加入歌单", listOf(AiTurn("observed-qq", "observed-list")), catalog())
                fail("History cannot authorize identifiers")
            } catch (_: AiFailure) { }
        }
    }

    @Test fun mixedKnownUnknownDuplicateAndOversizedSongListsFailAtomically() {
        val lists = listOf("[\"observed-qq\",\"fake\"]", "[\"observed-qq\",\"observed-qq\"]", "[]",
            "[" + List(11) { "\"observed-qq\"" }.joinToString() + "]", "[123]")
        lists.forEach { ids ->
            try {
                AiToolValidation.proposal("propose_save_to_library", json("{\"song_ids\":$ids}"), mapOf(song.id to song), emptyMap())
                fail("Invalid list accepted")
            } catch (_: AiFailure) { }
        }
    }

    @Test fun sleepAndCreateValidateTypesBoundsAndUnexpectedFields() {
        listOf("""{"minutes":0}""", """{"minutes":1441}""", """{"minutes":"30"}""",
            """{"minutes":1.5}""", """{"minutes":30,"fade_seconds":10}""").forEach { args ->
            try { AiToolValidation.proposal("propose_sleep", json(args), emptyMap(), emptyMap()); fail() }
            catch (_: AiFailure) { }
        }
        assertEquals(30, (AiToolValidation.proposal("propose_sleep", json("""{"minutes":30}"""), emptyMap(), emptyMap()) as AiAction.SetSleep).minutes)
        for (name in listOf(" ", "a".repeat(61))) {
            try { AiToolValidation.proposal("propose_create_playlist", buildJsonObject { put("name", name); put("song_ids", JsonArray(emptyList())) }, emptyMap(), emptyMap()); fail() }
            catch (_: AiFailure) { }
        }
    }

    @Test fun disabledToolsCannotBeInvokedAndUnknownModelDoesNotReachNetwork() = runBlocking {
        for (toolName in listOf("search_qq", "propose_sleep", "delete_files")) {
            try {
                DeepSeekClient(ChatTransport { _, _ -> tool(toolName, "{}") }).ask("unused", DeepSeekClient.DEFAULT_MODEL,
                    "需求", emptyList(), catalog(online = false, sleep = false))
                fail("Disabled tool accepted")
            } catch (_: AiFailure) { }
        }
        try {
            DeepSeekClient(ChatTransport { _, _ -> error("Network must not run") }).ask("unused", "invented-model", "需求", emptyList(), catalog())
            fail()
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun finalJsonCannotSmuggleActions() = runBlocking {
        val response = json("""{"choices":[{"message":{"content":"{\"reply\":\"done\",\"recommendations\":[],\"actions\":[{\"minutes\":30}]}"}}]}""")
        val answer = DeepSeekClient(ChatTransport { _, _ -> response }).ask("unused", DeepSeekClient.DEFAULT_MODEL, "需求", emptyList(), catalog())
        assertTrue(answer.actions.isEmpty())
    }
}
