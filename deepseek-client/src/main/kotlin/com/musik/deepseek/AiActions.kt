package com.musik.deepseek

import kotlinx.serialization.json.*
import java.util.UUID

/** Only opaque handles and display metadata. Never provider credentials or storage paths. */
data class LibraryPlaylist(val id: String, val name: String)
data class OnlineSearchPage(val songs: List<LibrarySong>, val hasMore: Boolean)

interface ArtistPlaylistCatalog {
    suspend fun artistSongs(artist: String): List<LibrarySong>
}
interface QqPlaylistCatalog {
    suspend fun qqPlaylists(): List<LibraryPlaylist>
}

/** A proposal is inert. Only the app's explicit confirmation handler may execute it. */
sealed class AiAction {
    val id: String = UUID.randomUUID().toString()
    data class CreatePlaylist(val name: String, val songs: List<LibrarySong>, val allByArtist: Boolean = false) : AiAction()
    data class AddToPlaylist(val playlist: LibraryPlaylist, val songs: List<LibrarySong>) : AiAction()
    data class SaveToLibrary(val songs: List<LibrarySong>) : AiAction()
    data class SetSleep(val minutes: Int) : AiAction()
    class CancelSleep : AiAction()
}

/** Strict parsing matters: tool schemas are hints to the model, not enforcement. */
internal object AiToolValidation {
    fun fields(args: JsonObject, vararg expected: String) {
        if (args.keys != expected.toSet()) throw AiFailure("AI 操作参数无效，请重新提出需求")
    }
    fun string(args: JsonObject, key: String, max: Int, blank: Boolean = false): String {
        val value = (args[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw AiFailure("AI 操作参数无效")
        if (value.length > max || (!blank && value.isBlank()) || value.any { it.isISOControl() })
            throw AiFailure("AI 操作参数无效")
        return value
    }
    fun integer(args: JsonObject, key: String, range: IntRange): Int =
        (args[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in range }
            ?: throw AiFailure("AI 操作数值超出范围")

    fun proposal(name: String, args: JsonObject, songs: Map<String, LibrarySong>, playlists: Map<String, LibraryPlaylist>): AiAction {
        fun selected(allowEmpty: Boolean = false): List<LibrarySong> {
            val ids = args["song_ids"] as? JsonArray ?: throw AiFailure("AI 歌曲列表无效")
            if (ids.size > DeepSeekClient.MAX_PICKS || (!allowEmpty && ids.isEmpty())) throw AiFailure("每次操作请选择 1–${DeepSeekClient.MAX_PICKS} 首歌曲")
            val selected = ids.map { value ->
                val id = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                songs[id] ?: throw AiFailure("操作包含本轮未查询的歌曲，请重新搜索后确认")
            }
            if (selected.distinctBy { it.id }.size != selected.size) throw AiFailure("AI 操作包含重复歌曲")
            return selected
        }
        return when (name) {
            "propose_create_playlist" -> {
                fields(args, "name", "song_ids")
                AiAction.CreatePlaylist(string(args, "name", 60).trim(), selected(allowEmpty = true))
            }
            "propose_add_to_playlist" -> {
                fields(args, "playlist_id", "song_ids")
                val playlist = playlists[string(args, "playlist_id", 128)] ?: throw AiFailure("请先查询当前歌单后再提出添加操作")
                AiAction.AddToPlaylist(playlist, selected())
            }
            "propose_save_to_library" -> {
                fields(args, "song_ids")
                val selected = selected()
                if (selected.any { it.source != "qq" }) throw AiFailure("仅可保存已查询的 QQ 歌曲信息")
                AiAction.SaveToLibrary(selected)
            }
            "propose_sleep" -> {
                fields(args, "minutes")
                AiAction.SetSleep(integer(args, "minutes", 1..1440))
            }
            "propose_cancel_sleep" -> { fields(args); AiAction.CancelSleep() }
            else -> throw AiFailure("AI 请求了不支持的操作")
        }
    }
}

internal fun aiTool(name: String, description: String, fields: Map<String, JsonObject>): JsonObject = buildJsonObject {
    put("type", "function")
    put("function", buildJsonObject {
        put("name", name); put("description", description)
        put("parameters", buildJsonObject {
            put("type", "object"); put("additionalProperties", false)
            put("properties", JsonObject(fields))
            put("required", JsonArray(fields.keys.map(::JsonPrimitive)))
        })
    })
}

internal fun extraTools(catalog: LocalCatalog): List<JsonObject> = buildList {
    fun string(max: Int) = buildJsonObject { put("type", "string"); put("maxLength", max) }
    fun integer(min: Int, max: Int) = buildJsonObject { put("type", "integer"); put("minimum", min); put("maximum", max) }
    add(aiTool("discover_music","全网查询作品、榜单、唱片与关联艺人线索；用曲库核对后推荐",mapOf("query" to string(128))))
    val songIds = buildJsonObject {
        put("type", "array"); put("maxItems", DeepSeekClient.MAX_PICKS); put("uniqueItems", true)
        put("items", string(128))
    }
    if (catalog.supportsQqSearch) add(aiTool("search_qq", "搜索 QQ 音乐，每页最多20首；只返回元数据，不获取音频", mapOf("query" to string(80), "page" to integer(1, 100))))
    if (catalog.supportsActions) {
        add(aiTool("list_playlists", "查询设备上的自建歌单，用返回的精确 id 提议添加歌曲", emptyMap()))
        if (catalog is ArtistPlaylistCatalog)
            add(aiTool("propose_artist_playlist","按艺人精确匹配资料库的全部歌曲并提议新建歌单，用户确认后执行",mapOf("artist" to string(100),"name" to string(60))))
        if (catalog is QqPlaylistCatalog && catalog.supportsQqSearch)
            add(aiTool("list_qq_playlists","查询当前 QQ 音乐账号可添加歌曲的自建歌单",emptyMap()))
        add(aiTool("propose_create_playlist", "提议新建设备歌单，可附本轮查到的歌曲；用户确认后执行", mapOf("name" to string(60), "song_ids" to songIds)))
        add(aiTool("propose_add_to_playlist", "提议将本轮查询歌曲加入已查到的设备歌单；用户确认后执行", mapOf("playlist_id" to string(128), "song_ids" to songIds)))
        if(catalog.supportsQqSearch) add(aiTool("propose_save_to_library", "提议将本轮查到的 QQ 歌曲信息保存到本地音乐库，不下载音频；用户确认后执行", mapOf("song_ids" to songIds)))
    }
    if (catalog.supportsSleep) {
        add(aiTool("propose_sleep", "提议设置睡眠定时，到时暂停播放；用户确认后执行", mapOf("minutes" to integer(1, 1440))))
        add(aiTool("propose_cancel_sleep", "提议取消睡眠定时；用户确认后执行", emptyMap()))
    }
}
