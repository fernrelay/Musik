package com.qingyin.a306player.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import android.app.WallpaperColors
import android.graphics.Color as AndroidColor
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** One bounded, device-local wallpaper; no upload, original-file retention or URI grant. */
object CustomBackground {
    private val mutex=Mutex()
    private var loaded=false
    val image=MutableStateFlow<ImageBitmap?>(null)
    private fun file(context:Context)=AtomicFile(File(context.filesDir,"musik-background.webp"))
    private val fetchMutex = Mutex()
    val bing = MutableStateFlow(false)
    val bingColor = MutableStateFlow<Int?>(null)
    private const val JOB = 30622
    private const val URL_TODAY = "https://api.bimg.cc/today?w=1920&h=1080&mkt=zh-CNbing"
    private fun prefs(c: Context) = c.getSharedPreferences("musik-wallpaper", Context.MODE_PRIVATE)
    private fun bingFile(c: Context) = AtomicFile(File(c.filesDir, "musik-bing.webp"))
    private fun isBing(c: Context) = prefs(c).getBoolean("bing", false)
    private fun readImage(stored: AtomicFile) = runCatching {
        stored.openRead().close()
        decode(ImageDecoder.createSource(stored.baseFile)).asImageBitmap()
    }.getOrNull()

    fun themeColor(c: Context, dark: Boolean): Int? {
        val prefs = prefs(c)
        return if (isBing(c) && prefs.contains("color")) readable(prefs.getInt("color", 0), dark) else null
    }

    fun readable(color: Int, dark: Boolean): Int {
        val surface = if (dark) AndroidColor.BLACK else 0xffeef1f5.toInt()
        val target = if (dark) AndroidColor.WHITE else AndroidColor.BLACK
        for (step in 0..10) {
            val tone = ColorUtils.blendARGB(color, target, step / 10f)
            if (ColorUtils.calculateContrast(tone, surface) >= 4.5) return tone
        }
        return target
    }
    private fun decode(source:ImageDecoder.Source)=ImageDecoder.decodeBitmap(source) {decoder,info,_->
        val scale=(1600f/maxOf(info.size.width,info.size.height)).coerceAtMost(1f)
        decoder.setTargetSize((info.size.width*scale).toInt().coerceAtLeast(1),(info.size.height*scale).toInt().coerceAtLeast(1))
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
    }
    suspend fun load(context:Context)=withContext(Dispatchers.IO) {mutex.withLock {
        if(!loaded) {
            bing.value = isBing(context)
            if (bing.value) bingColor.value = prefs(context).takeIf { it.contains("color") }?.getInt("color", 0)
            image.value = readImage(if (bing.value) bingFile(context) else file(context))
            if (bing.value) scheduleRefresh(context)
            loaded=true
        }
    }}
    suspend fun import(context:Context,uri:Uri)=withContext(Dispatchers.IO) {mutex.withLock {
        val bitmap=decode(ImageDecoder.createSource(context.contentResolver,uri))
        persist(file(context), bitmap)
        disableBing(context)
        image.value = bitmap.asImageBitmap()
        loaded = true
    }}

    private fun persist(stored: AtomicFile, bitmap: Bitmap) {
        val output=stored.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY,90,output))
            stored.finishWrite(output)
        } catch(error:Exception) {stored.failWrite(output);throw error}
    }

    private fun disableBing(c: Context) {
        prefs(c).edit().putBoolean("bing", false).apply()
        bing.value = false
        bingColor.value = null
        c.getSystemService(JobScheduler::class.java).cancel(JOB)
    }

    private fun scheduleRefresh(c: Context) {
        val scheduler = c.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB) == null) {
            scheduler.schedule(JobInfo.Builder(JOB, ComponentName(c, BingWallpaperJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setPeriodic(3 * 60 * 60 * 1000L).build())
        }
    }

    suspend fun selectBing(c: Context): Boolean {
        withContext(Dispatchers.IO) { mutex.withLock {
            prefs(c).edit().putBoolean("bing", true).apply()
            bing.value = true
            image.value = readImage(bingFile(c))
            bingColor.value = prefs(c).takeIf { it.contains("color") }?.getInt("color", 0)
            loaded = true
            scheduleRefresh(c)
        } }
        return refresh(c)
    }

    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        fetchMutex.withLock {
            if (!isBing(c)) return@withLock true
            val today = LocalDate.now().toString()
            if (prefs(c).getString("day", null) == today && bingFile(c).baseFile.isFile) return@withLock true
            val temp = File.createTempFile("bing-", ".image", c.cacheDir)
            try {
                val conn = URL(URL_TODAY).openConnection() as HttpsURLConnection
                try {
                    conn.connectTimeout = 12000
                    conn.readTimeout = 15000
                    check(conn.responseCode == 200)
                    conn.inputStream.use { input -> temp.outputStream().use { output ->
                        var size = 0
                        val buffer = ByteArray(16384)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            size += n
                            require(size <= 12 * 1024 * 1024)
                            output.write(buffer, 0, n)
                        }
                    } }
                } finally { conn.disconnect() }
                val bitmap = decode(ImageDecoder.createSource(temp))
                val colors = WallpaperColors.fromBitmap(bitmap)
                val color = colors.primaryColor.toArgb()
                mutex.withLock {
                    if (isBing(c)) {
                        persist(bingFile(c), bitmap)
                        prefs(c).edit().putString("day", today).putInt("color", color).apply()
                        bingColor.value = color
                        image.value = bitmap.asImageBitmap()
                        loaded = true
                    }
                }
                true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { false }
            finally { temp.delete() }
        }
    }

    suspend fun reset(context:Context)=withContext(Dispatchers.IO) {mutex.withLock {
        disableBing(context)
        file(context).delete();image.value=null;loaded=true
    }}
}

@Composable fun rememberCustomBackground():ImageBitmap? {
    val context=LocalContext.current.applicationContext
    LaunchedEffect(context) {CustomBackground.load(context)}
    return CustomBackground.image.collectAsState().value
}
