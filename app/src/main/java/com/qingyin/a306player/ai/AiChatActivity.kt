package com.qingyin.a306player.ai

import androidx.compose.runtime.*
import com.musik.deepseek.*
import com.qingyin.a306player.PodHomeActivity

internal fun AiAction.proposedSongs() = when (this) {
    is AiAction.CreatePlaylist -> songs
    is AiAction.AddToPlaylist -> songs
    is AiAction.SaveToLibrary -> songs
    else -> emptyList()
}

internal class AiExchange(val prompt: String, val catalog: LocalMusicCatalog) {
    val id = java.util.UUID.randomUUID().toString()
    var answer by mutableStateOf<AiAnswer?>(null)
    var notice by mutableStateOf<String?>(null)
    var destinationId by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var sources by mutableStateOf<List<WebSource>>(emptyList())
    var lyricTrack: TrackQuery? = null
    var lyricCacheId: String = ""
    var lyricChoices by mutableStateOf<LyricChoices?>(null)
    private val selections = mutableMapOf<String, androidx.compose.runtime.snapshots.SnapshotStateList<String>>()
    fun selection(action: AiAction) = selections.getOrPut(action.id) {
        mutableStateListOf<String>().apply {
            if (action is AiAction.CreatePlaylist && action.allByArtist) addAll(action.songs.map { it.id })
            else action.proposedSongs().singleOrNull()?.let { add(it.id) }
        }
    }
    val actionResults = mutableStateMapOf<String, String>()
}

internal object AiChatMemory {
    val exchanges = mutableStateListOf<AiExchange>()
    var draft by mutableStateOf("")
    fun clear() { exchanges.clear(); draft = "" }
}
class AiChatActivity : PodHomeActivity() {
    override val entry get() = Entry.Assistant
}
