package com.qingyin.a306player.kugou

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Older HTTPS service sessions keep their original origin and queue identity. */
internal class KugouAccount private constructor(private val base: HttpUrl?, private val cookies: MutableMap<String, String>, private val transport: OkHttpClient) {
    val user get() = cookies["userid"].orEmpty()
    val tag get() = MessageDigest.getInstance("SHA-256").digest(("${base ?: "kugou-direct"}|$user").toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }

    private fun get(path: String, vararg params: Pair<String, String>): JSONObject {
        val url = requireNotNull(base).newBuilder().addPathSegments(path).apply {
            params.forEach { (k,v) -> addQueryParameter(k,v) }
            addQueryParameter("timestamp", System.currentTimeMillis().toString())
        }.build()
        val request = Request.Builder().url(url).apply {
            if (cookies.isNotEmpty()) header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }.build()
        return transport.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("酷狗服务返回 ${response.code}")
            val result = JSONObject(response.body?.string() ?: throw IOException("酷狗服务返回空数据"))
            if (result.optInt("status", 1) == 0 || result.optInt("error_code") != 0 ||
                result.optInt("errcode") != 0 || result.optInt("code",200) >= 400)
                throw IOException("酷狗服务未接受请求，请检查账号和服务状态")
            Cookie.parseAll(url, response.headers).forEach { cookie ->
                if (cookie.expiresAt <= System.currentTimeMillis()) cookies.remove(cookie.name)
                else cookies[cookie.name] = cookie.value
            }
            result
        }
    }

    suspend fun page(context: Context, playlist: String?, page: Int): KugouPage<JSONObject> {
        val rows: JSONArray
        val more: Boolean
        if (base == null) {
            val args = JSONObject(cookies).put("page", page).put("id", playlist)
            val response = KugouDart.request(context, if (playlist == null) "playlists" else "tracks", args)
            rows = response.getJSONArray("rows")
            more = response.getBoolean("more")
        } else {
            val paging = arrayOf("page" to page.toString(), "pagesize" to "30")
            rows = if (playlist == null) get("user/playlist", *paging).accountRows()
                else get("playlist/track/all", "id" to playlist, *paging).accountRows()
            more = rows.length() >= 30
        }
        return KugouPage((0 until rows.length()).mapNotNull(rows::optJSONObject), more)
    }

    suspend fun playback(context: Context, hash: String, albumId: Long, audioId: Long): JSONObject {
        if (base != null) return get("song/url", "hash" to hash)
        val args = JSONObject(cookies).put("hash", hash).put("albumId", albumId).put("audioId", audioId)
        return KugouDart.request(context, "playback", args)
    }

    fun persist(context: Context) {
        val json = JSONObject().put("base", base?.toString()).put("cookies", JSONObject(cookies))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        prefs(context).edit().putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }

    companion object {
        private const val ALIAS = "musik.kugou.session"
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
        fun prefs(context: Context) = context.getSharedPreferences("musik-kugou", 0)
        fun fromLogin(data: JSONObject): KugouAccount {
            require(data.getLong("userid") > 0 && !data.isNull("token") && data.getString("token").isNotBlank())
            val fields = listOf("userid", "token", "mid", "dfid").filter { !data.isNull(it) }
            return KugouAccount(null, fields.associateWith { data.getString(it) }.toMutableMap(), http)
        }
        fun read(context: Context): KugouAccount? {
            val saved = prefs(context).getString("session", null) ?: return null
            return runCatching {
                val blob = Base64.decode(saved, Base64.DEFAULT)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(0,12)))
                val json = JSONObject(String(cipher.doFinal(blob.copyOfRange(12,blob.size)), Charsets.UTF_8))
                val data = json.getJSONObject("cookies")
                KugouAccount(json.optString("base").takeIf { it.isNotEmpty() }?.toHttpUrl(), data.keys().asSequence().associateWith { data.getString(it) }.toMutableMap(), http)
            }.getOrNull()
        }
        fun logout(context: Context) { prefs(context).edit().remove("session").apply() }
        @Synchronized private fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS,null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
        }
    }
}

internal fun JSONObject.accountRows(): JSONArray {
    val data = optJSONObject("data")
    return data?.optJSONArray("info") ?: data?.optJSONArray("lists") ?: data?.optJSONArray("list")
        ?: data?.optJSONArray("songs") ?: data?.optJSONArray("data") ?: optJSONArray("data")
        ?: throw IOException("当前服务返回了无法识别的歌单格式")
}
