package com.musik.deepseek

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Hand-written response transcripts exercise the boundary, not a simulated live account. */
class DeepSeekClientTest {
    private val song=LibrarySong("opaque-7","夜曲 (Live)","测试艺人","现场专辑",240000)
    private val catalog=object:LocalCatalog {
        override suspend fun overview()=LibraryOverview(81,listOf("测试艺人"))
        override suspend fun search(query:String,offset:Int):LibraryPage {
            assertEquals("测试艺人",query); assertEquals(40,offset)
            return LibraryPage(81,listOf(song))
        }
    }
    private fun response(json:String)=Json.parseToJsonElement(json).jsonObject
    private val toolResponse="""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"id":"call-1","type":"function","function":{"name":"search_library","arguments":"{\"query\":\"测试艺人\",\"offset\":40}"}}]}}]}"""
    private val finalResponse="""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"{\"reply\":\"保留现场版本，风格判断仅供参考。\",\"recommendations\":[{\"id\":\"opaque-7\",\"reason\":\"符合你的需求\"},{\"id\":\"content://invented\",\"reason\":\"fake\"},{\"id\":\"opaque-7\",\"reason\":\"duplicate\"}]}"}}]}"""
    @Test fun independentlyWrittenTranscriptFiltersUnknownAndDuplicateIds()=runBlocking {
        val requests=mutableListOf<JsonObject>()
        val client=DeepSeekClient(ChatTransport { _,body -> requests+=body; response(if(requests.size==1) toolResponse else finalResponse) })
        val answer=client.ask("not-a-real-key",DeepSeekClient.DEFAULT_MODEL,"晚上想听现场版本",emptyList(),catalog)
        assertEquals(1,answer.picks.size); assertEquals(song,answer.picks.single().song)
        assertEquals(2,answer.discarded)
        val tool=requests[1]["messages"]!!.jsonArray.last().jsonObject
        assertEquals("tool",tool["role"]!!.jsonPrimitive.content)
        assertEquals("call-1",tool["tool_call_id"]!!.jsonPrimitive.content)
        val page=Json.parseToJsonElement(tool["content"]!!.jsonPrimitive.content).jsonObject
        assertEquals(41,page["nextOffset"]!!.jsonPrimitive.int)
        val exported=page["songs"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("id","title","artist","album","durationMs"),exported.keys)
        assertEquals("夜曲 (Live)",exported["title"]!!.jsonPrimitive.content)
        assertFalse(requests.joinToString().contains("not-a-real-key"))
    }
    @Test fun finalCannotRecommendAnySongWithoutToolEvidence()=runBlocking {
        val result=DeepSeekClient(ChatTransport { _,_ -> response(finalResponse) }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",emptyList(),catalog)
        assertTrue(result.picks.isEmpty()); assertEquals(3,result.discarded)
    }
    @Test fun paginationAndCallBudgetAreBounded()=runBlocking {
        var calls=0
        try {
            DeepSeekClient(ChatTransport { _,_ -> calls++; response(toolResponse) }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",emptyList(),catalog)
            fail("Repeated tool calls must stop")
        } catch(e:AiFailure) { assertTrue(e.userMessage.contains("上限")); assertEquals(8,calls) }
    }
    @Test fun arbitraryToolsAndInvalidOffsetsCannotReachCatalog()=runBlocking {
        for(bad in listOf(toolResponse.replace("search_library","delete_files"),toolResponse.replace("40","-1"))) {
            var reads=0
            val guarded=object:LocalCatalog {
                override suspend fun overview()=LibraryOverview(1,emptyList())
                override suspend fun search(query:String,offset:Int):LibraryPage { reads++; error("must not run") }
            }
            try { DeepSeekClient(ChatTransport { _,_ -> response(bad) }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",emptyList(),guarded); fail() }
            catch(_:AiFailure) { assertEquals(0,reads) }
        }
    }
    @Test fun artistCatalogSearchWithoutNumberSeeksMultiplePages() {
        assertEquals(12,DeepSeekClient.desiredCount("搜索周杰伦的歌曲"))
        assertEquals(12,DeepSeekClient.desiredCount("find songs by Faith Hill"))
        assertEquals(1,DeepSeekClient.desiredCount("找一首安静的歌曲"))
    }

    @Test fun requestedCountPagesPastFirstResultsAndKeepsMoreThanTenPicks()=runBlocking {
        val songs=(1..45).map {i ->song.copy(id="s$i",title="Track $i")}
        val pages=mutableListOf<Int>()
        val library=object:LocalCatalog {
            override val supportsQqSearch=true
            override suspend fun overview()=LibraryOverview(0,emptyList())
            override suspend fun search(query:String,offset:Int)=LibraryPage(0,emptyList())
            override suspend fun searchQq(query:String,page:Int):OnlineSearchPage {
                pages+=page
                return OnlineSearchPage(songs.drop((page-1)*20).take(20),page<3)
            }
        }
        val fetch=toolResponse.replace("search_library","search_qq").replace("offset\\\":40","page\\\":1")
        var calls=0
        val client=DeepSeekClient(ChatTransport { _,_ ->
            calls++
            if(calls==1) response(fetch)
            else {
                val count=if(calls==2) 3 else 25
                val result=buildJsonObject {
                    put("reply","推荐曲目"); put("recommendations",buildJsonArray {
                        songs.take(count).forEach { add(buildJsonObject {put("id",it.id)}) }
                    })
                }
                buildJsonObject {put("choices",buildJsonArray {add(buildJsonObject {put("message",buildJsonObject {put("content",result.toString())})})})}
            }
        })
        val answer=client.ask("test",DeepSeekClient.DEFAULT_MODEL,"找二十五首歌曲",emptyList(),library)
        assertEquals(listOf(1,2,3),pages)
        assertEquals(25,answer.picks.size)
        assertEquals(3,calls)
    }

    @Test fun emptyLibraryDoesNotSendARequest()=runBlocking {
        val empty=object:LocalCatalog {
            override suspend fun overview()=LibraryOverview(0,emptyList())
            override suspend fun search(query:String,offset:Int)=error("No search")
        }
        try { DeepSeekClient(ChatTransport { _,_ -> error("No HTTP") }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",emptyList(),empty); fail() }
        catch(e:AiFailure) { assertTrue(e.userMessage.contains("没有可读歌曲")) }
    }
    @Test fun truncatedOrMalformedFinalIsNotShownAsSuccessfulRecommendation()=runBlocking {
        for(raw in listOf("""{"choices":[{"finish_reason":"length","message":{"content":"{}"}}]}""", """{"choices":[{"message":{"content":"not JSON"}}]}""")) {
            try { DeepSeekClient(ChatTransport { _,_ -> response(raw) }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",emptyList(),catalog); fail() }
            catch(_:AiFailure) { }
        }
    }
    @Test fun historyIsBoundedAndUnknownMetadataIsNotAdded()=runBlocking {
        var body:JsonObject?=null
        DeepSeekClient(ChatTransport { _,b -> body=b; response(finalResponse) }).ask("unused",DeepSeekClient.DEFAULT_MODEL,"放松",List(100){ AiTurn("q$it","a$it") },catalog)
        val messages=body!!["messages"]!!.jsonArray
        assertEquals(6,messages.count { it.jsonObject["role"]?.jsonPrimitive?.content=="assistant" })
        assertFalse(messages.toString().contains("q90"))
    }
    @Test fun httpAuthenticationErrorsAreSanitizedAndNoCookiesAreSent()=runBlocking {
        for(code in listOf(401,402,429,500)) {
            val http=OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals("https://api.deepseek.com/chat/completions",chain.request().url.toString())
                assertEquals("Bearer private-test-only",chain.request().header("Authorization"))
                assertNull(chain.request().header("Cookie"))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                    .body("sensitive server body private-test-only".toResponseBody()).build()
            }.build()
            try { DeepSeekHttpTransport(http).complete("private-test-only",buildJsonObject {}); fail() }
            catch(e:AiFailure) { assertFalse(e.message!!.contains("private-test-only")); assertFalse(e.message!!.contains("sensitive")) }
        }
    }
    @Test fun oversizedResponseIsRejected()=runBlocking {
        val http=OkHttpClient.Builder().addInterceptor { chain -> Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body("x".repeat(256*1024+1).toResponseBody()).build() }.build()
        try { DeepSeekHttpTransport(http).complete("unused",buildJsonObject {}); fail() }
        catch(e:AiFailure) { assertTrue(e.message!!.contains("过大")) }
    }
    @Test fun cancellationCancelsAnActualPendingSocketCall()=runBlocking {
        // Rewrite only in this JVM test to a private loopback server that never responds.
        ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress()).use { server ->
            val accepted=CountDownLatch(1)
            var socket:java.net.Socket?=null
            val thread=Thread { runCatching { socket=server.accept(); accepted.countDown() } }.apply { isDaemon=true; start() }
            val client=OkHttpClient.Builder().addInterceptor { chain -> chain.proceed(chain.request().newBuilder().url("http://127.0.0.1:${server.localPort}/").build()) }.build()
            try {
                val job=launch(Dispatchers.IO) { DeepSeekHttpTransport(client).complete("test-only",buildJsonObject {}) }
                assertTrue(accepted.await(4,TimeUnit.SECONDS)); job.cancelAndJoin()
                val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3)
                while(client.dispatcher.runningCallsCount()>0 && System.nanoTime()<deadline) delay(10)
                assertEquals(0,client.dispatcher.runningCallsCount()); assertTrue(job.isCancelled)
            } finally { socket?.close(); client.dispatcher.executorService.shutdownNow(); client.connectionPool.evictAll(); thread.join(1000) }
        }
    }
}
