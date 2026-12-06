package com.qingyin.a306player.kugou

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

/** Each session belongs exclusively to the HTTPS service the listener selected. */
internal class KugouAccount private constructor(val base: HttpUrl, private val cookies: MutableMap<String, String>, private val transport: OkHttpClient) {
    val user get() = cookies["userid"].orEmpty()
    val tag get() = MessageDigest.getInstance("SHA-256").digest(("$base|$user").toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }

    fun get(path: String, vararg params: Pair<String, String>): JSONObject {
        val url = base.newBuilder().addPathSegments(path).apply {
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

    fun poll(key: String): Int {
        val data = get("login/qr/check", "key" to key).getJSONObject("data")
        val status = data.getInt("status")
        if (status == 4) {
            for (field in listOf("userid","token")) {
                data.optString(field).takeIf { it.isNotBlank() }?.let { value ->
                    require(value.all { it.code in 33..126 && it != ';' })
                    cookies[field] = value
                }
            }
            require(user.isNotBlank() && !cookies["token"].isNullOrBlank())
        }
        return status
    }

    fun persist(context: Context) {
        val json = JSONObject().put("base", base.toString()).put("cookies", JSONObject(cookies))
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
        fun connect(address: String, transport: OkHttpClient = http): KugouAccount {
            val url = address.trim().trimEnd('/').toHttpUrlOrNull()
            require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                url.query == null && url.fragment == null) { "请输入完整的 HTTPS 服务地址" }
            return KugouAccount(url, mutableMapOf(), transport)
        }
        fun read(context: Context): KugouAccount? {
            val saved = prefs(context).getString("session", null) ?: return null
            return runCatching {
                val blob = Base64.decode(saved, Base64.DEFAULT)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(0,12)))
                val json = JSONObject(String(cipher.doFinal(blob.copyOfRange(12,blob.size)), Charsets.UTF_8))
                val data = json.getJSONObject("cookies")
                KugouAccount(json.getString("base").toHttpUrl(), data.keys().asSequence().associateWith { data.getString(it) }.toMutableMap(), http)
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
