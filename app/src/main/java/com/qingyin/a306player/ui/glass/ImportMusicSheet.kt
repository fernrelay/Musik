package com.qingyin.a306player.ui.glass

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.qingyin.a306player.R
import com.qingyin.a306player.data.LibraryIndexer
import com.qingyin.a306player.data.MEDIASTORE_DISPLAY_NAME
import com.qingyin.a306player.data.MEDIASTORE_TREE
import com.qingyin.a306player.data.MediaStoreImporter
import com.qingyin.a306player.data.MusicLibraryDatabase
import com.qingyin.a306player.data.MusicTreeEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One entry point for normal and special formats. SAF folders are scanned by
 * LibraryIndexer, while the system media library is imported through MediaStore.
 */
@Composable
internal fun ImportMusicSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val database = remember { MusicLibraryDatabase.get(context) }
    val folders by database.musicTreeDao().observeAll().collectAsState(initial = emptyList())
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("选择已授权文件夹，或直接导入系统音乐") }

    val mediaPermission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        @Suppress("DEPRECATION")
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val hasMediaPermission = ContextCompat.checkSelfPermission(context, mediaPermission) ==
        PackageManager.PERMISSION_GRANTED

    fun runImport(includeMedia: Boolean) {
        if (busy) return
        scope.launch {
            busy = true
            status = "正在读取文件夹…"
            try {
                val before = withContext(Dispatchers.IO) { database.localTrackDao().count() }
                withContext(Dispatchers.IO) {
                    LibraryIndexer(context.contentResolver, database).scanAll { progress ->
                        withContext(Dispatchers.Main) {
                            status = "正在导入 ${progress.treeName} · ${progress.processed}/${progress.discovered}"
                        }
                    }
                }
                if (includeMedia) {
                    withContext(Dispatchers.Main) { status = "正在读取系统媒体库…" }
                    val generation = System.currentTimeMillis()
                    val media = MediaStoreImporter.read(context, generation)
                    if (media.isNotEmpty()) {
                        withContext(Dispatchers.IO) {
                            val existing = database.localTrackDao().all()
                            val keyed = existing.filter { it.treeUri != MEDIASTORE_TREE }
                                .map { it.fileName.lowercase() to it.sizeBytes }.toSet()
                            val fresh = media.filter { (it.fileName.lowercase() to it.sizeBytes) !in keyed }
                            if (fresh.isNotEmpty()) {
                                database.localTrackDao().upsertAll(fresh)
                                database.localTrackDao().deleteNotInGeneration(MEDIASTORE_TREE, generation)
                                database.musicTreeDao().upsert(
                                    MusicTreeEntity(
                                        MEDIASTORE_TREE,
                                        MEDIASTORE_DISPLAY_NAME,
                                        generation,
                                        generation,
                                    )
                                )
                            }
                        }
                    }
                }
                val after = withContext(Dispatchers.IO) { database.localTrackDao().count() }
                status = when {
                    after > before -> "导入完成 · 新增 ${after - before} 首歌曲"
                    folders.isEmpty() && !includeMedia -> "还没有可读取的文件夹"
                    else -> "扫描完成 · 没有新增歌曲"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "导入失败：${e.message ?: e::class.java.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        runImport(granted)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }.isSuccess
            if (!persisted) {
                status = "无法保留该文件夹的读取权限，请重新选择"
                return@launch
            }
            val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
            val name = documentId.substringAfterLast(':').ifBlank { "已授权文件夹" }
            withContext(Dispatchers.IO) {
                database.musicTreeDao().upsert(
                    MusicTreeEntity(uri.toString(), name, System.currentTimeMillis()),
                )
            }
            status = "已添加文件夹：$name，点击“导入音乐”开始扫描"
        }
    }

    fun startImport() {
        if (hasMediaPermission) runImport(true)
        else permissionLauncher.launch(mediaPermission)
    }

    FullFrostedDialog("导入音乐", onDismiss) {
        Text(
            "应用可读取的文件夹",
            color = p.secondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (folders.isEmpty()) {
            Text(
                "还没有添加文件夹。添加后可以导入其中的音乐与 NCM/特殊格式。",
                color = p.text,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
        } else {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                folders.take(6).forEach { tree ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(if (tree.treeUri == MEDIASTORE_TREE)
                                R.drawable.ic_glass_library else R.drawable.ic_glass_folder),
                            null,
                            tint = p.accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(
                                tree.displayName,
                                color = p.text,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (tree.treeUri == MEDIASTORE_TREE) "系统媒体库" else "已授权文件夹",
                                color = p.secondary,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
                if (folders.size > 6) {
                    Text("还有 ${folders.size - 6} 个文件夹", color = p.secondary, fontSize = 10.sp)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DialogAction("添加文件夹", Modifier.weight(1f), enabled=!busy){folderPicker.launch(null)}
            DialogAction(if(busy) "导入中…" else "导入音乐",Modifier.weight(1f),selected=true,enabled=!busy){startImport()}
        }

        Text(
            status,
            color = if (status.startsWith("导入失败") || status.startsWith("无法")) p.accent else p.secondary,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
        )
        Text(
            "会统一扫描已添加文件夹和系统媒体库；支持 FLAC / MP3 / WAV / OGG / Opus / NCM。",
            color = p.secondary.copy(alpha = .8f),
            fontSize = 10.sp,
            lineHeight = 15.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
