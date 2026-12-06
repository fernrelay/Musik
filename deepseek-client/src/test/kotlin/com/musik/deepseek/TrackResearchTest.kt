package com.musik.deepseek

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TrackResearchTest {
    private val song=TrackQuery("Example","Cover artist","Album",180)
    private val noChat=ChatTransport { _,_ -> error("Unexpected chat request") }
    private val url="https://example.org/liner-notes"
    private fun obj(s:String)=Json.parseToJsonElement(s).jsonObject
    private fun model(body:JsonObject)=buildJsonObject {
        put("status","completed")
        put("output",buildJsonArray { add(buildJsonObject {
            put("type","message"); put("content",buildJsonArray { add(buildJsonObject {
                put("type","output_text"); put("text",body.toString())
            }) })
        }) })
    }
    private fun web(report:JsonObject)=ResearchTransport { endpoint, _, body ->
        when(endpoint) {
            DeepSeekEndpoint.SEARCH -> obj("""{"results":[{"url":"$url","title":"Liner notes","summary":"Recording history"}]}""")
            DeepSeekEndpoint.FETCH -> obj("""{"content":"Menu\nOriginal first line\nOriginal second line\nFooter"}""")
            DeepSeekEndpoint.RESEARCH -> {
                assertEquals("deepseek-flash",body.getValue("model").jsonPrimitive.content)
                assertEquals("max",body.getValue("reasoning").jsonObject.getValue("effort").jsonPrimitive.content)
                assertEquals("deepseek_web_search",body.getValue("tools").jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content)
                assertFalse(body.containsKey("text"))
                val tags=obj(body.getValue("input").jsonPrimitive.content).getValue("track").jsonObject
                assertEquals(song.album,tags.getValue("album").jsonPrimitive.content)
                assertEquals(song.artist,tags.getValue("artist").jsonPrimitive.content)
                assertEquals(song.title,tags.getValue("title").jsonPrimitive.content)
                model(report)
            }
            else -> error("Unexpected endpoint")
        }
    }
    private fun reply(data:JsonObject)=buildJsonObject {
        put("choices",buildJsonArray { add(buildJsonObject {
            put("message",buildJsonObject { put("content",data.toString()) })
        }) })
    }

    @Test fun albumTakesPriorityAndOriginalSingerRemainsSelectable()=runBlocking {
        val library=Json.parseToJsonElement("""[
            {"id":1,"trackName":"Example","artistName":"Cover artist","duration":180,"plainLyrics":"B"},
            {"id":2,"trackName":"Example (Live)","artistName":"Another artist","albumName":"Album","duration":195,"plainLyrics":"A"}
        ]""")
        val service=TrackResearch(noChat,{library},web(obj("""{"versions":[{"title":"Example","artist":"Original artist","url":"$url","comparison":"原唱录音"}]}""")))
        val hits=service.candidates("test",song).candidates
        assertEquals(3,hits.size)
        assertEquals("Album",hits.first().album)
        assertEquals("Cover artist",hits[1].artist)
        assertEquals("Original artist",hits.last().artist)
    }
    @Test fun notesAreOneParagraphAndCitationsResolveToRetrievedPages()=runBlocking {
        val report=obj("""{"paragraph":"第一句。\n第二句。","urls":["$url","https://example.org/invented"]}""")
        val note=TrackResearch(noChat,{error("Unexpected lyrics request")},web(report)).notes("test",song)
        assertEquals("第一句。 第二句。",note.text)
        assertEquals(url,note.sources.single().url)
    }
    @Test fun referencesByNumberSurviveMissingModelUrls()=runBlocking {
        val report=obj("""{"paragraph":"一段唱片手记。","sourceIds":[1,999]}""")
        val note=TrackResearch(noChat,{error("Unexpected lookup")},web(report)).notes("test",song)
        assertEquals(url,note.sources.single().url)
    }

    @Test fun unlinkedDraftIsRewrittenFromNumberedEvidence()=runBlocking {
        val editor=ChatTransport { _,body ->
            assertTrue(body.toString().contains("Recording history"))
            reply(obj("""{"paragraph":"来自资料的手记。","sourceIds":[1]}"""))
        }
        val note=TrackResearch(editor,{error("Unexpected lookup")},web(obj("""{"paragraph":"未引述的草稿。"}"""))).notes("test",song)
        assertEquals("来自资料的手记。",note.text)
        assertEquals(url,note.sources.single().url)
    }

    @Test fun chosenWebLyricsUseVerbatimLinesFromSelectedPage()=runBlocking {
        val selector=ChatTransport { _,_ -> reply(obj("""{"ranges":[[1,2]]}""")) }
        val service=TrackResearch(selector,{error("Unexpected lookup")},web(obj("{}")))
        val chosen=LyricCandidate("Example","Original artist","",0,WebSource("Liner notes",url,""))
        assertEquals("Original first line\nOriginal second line",service.selectedLyrics("test",song,chosen).plain)
    }
    @Test fun failedWebSearchStillReturnsLrcCandidatesWithWarning()=runBlocking {
        val library=Json.parseToJsonElement("""[{"id":1,"trackName":"Example","plainLyrics":"Example line"}]""")
        val service=TrackResearch(noChat,{library}, ResearchTransport { _,_,_ -> throw AiFailure("无法联网") })
        val choices=service.candidates("test",song)
        assertEquals("无法联网",choices.warning)
        assertEquals("Example line",choices.candidates.single().lyrics?.plain)
    }
    @Test fun translationPreservesRepeatedLinesAndRejectsIncompleteReply()=runBlocking {
        val lines=listOf("First line","Second line","First line")
        val service=TrackResearch(ChatTransport { _,_ -> reply(obj("""{"1":"第二行","0":"第一行"}""")) })
        val translated=service.translate("test",DeepSeekClient.DEFAULT_MODEL,song,lines)
        assertEquals(listOf("第一行","第二行","第一行"),lines.map(translated::get))
        val incomplete=TrackResearch(ChatTransport { _,_ -> reply(obj("""{"0":"第一行"}""")) })
        assertThrows(AiFailure::class.java) {runBlocking {incomplete.translate("test",DeepSeekClient.DEFAULT_MODEL,song,lines)}}
        Unit
    }
}
