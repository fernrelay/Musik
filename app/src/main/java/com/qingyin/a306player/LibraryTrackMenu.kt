package com.qingyin.a306player

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.data.MEDIASTORE_TREE
import com.qingyin.a306player.ui.glass.FullFrostedDialog
import com.qingyin.a306player.ui.glass.LocalGlassPalette
import java.text.DateFormat
import java.util.Date

@Composable internal fun TrackProperties(track:LocalTrackEntity) {
    val palette=LocalGlassPalette.current
    val context=LocalContext.current
    val folder=track.relativePath.trimEnd('/')
    val location=if(track.treeUri==MEDIASTORE_TREE) listOf(folder,track.fileName).filter { it.isNotEmpty() }.joinToString("/") else folder
    val modified=if(track.treeUri==MEDIASTORE_TREE && track.lastModified in 1..9_999_999_999L)
        track.lastModified*1000 else track.lastModified
    val fields=listOf(
        "文件名" to track.fileName,
        "位置" to location,
        "文件 URI" to track.documentUri,
        "文件格式" to if (track.extension.equals("ncm",true)) "NCM / ${track.format}" else track.format,
        "大小" to track.sizeBytes.takeIf { it>=0 }?.let { Formatter.formatFileSize(context,it) },
        "时长" to track.durationMs?.let { "%d:%02d".format(it/60_000,it/1000%60) },
        "采样率" to track.sampleRate?.let { "$it Hz" }, "位深" to track.bitDepth?.let { "$it bit" },
        "声道" to track.channels?.toString(), "码率" to track.bitrateKbps?.let { "$it kbps" },
        "修改时间" to modified.takeIf { it>0 }?.let { DateFormat.getDateTimeInstance().format(Date(it)) },
    )
    fields.forEach { (label,value) ->
        Text(label,color=palette.secondary,fontSize=13.sp,modifier=Modifier.padding(top=10.dp))
        Text(value?.takeIf { it.isNotBlank() } ?: "未提供",color=palette.text,fontSize=16.sp)
    }
}
