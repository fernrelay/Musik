package com.qingyin.a306player.qq

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Dispatchers
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import com.qingyin.qqmusic.QqCredential

class QqCredentialVault(private val context: Context) {
    private val prefs = context.getSharedPreferences("qq-account-private", Context.MODE_PRIVATE)
    private val alias = "qingyin.qqmusic.account.aes"

    fun save(value: QqCredential) {
        val json = JSONObject().apply {
            put("musicId", value.musicId)
            put("stringMusicId", value.stringMusicId)
            put("musicKey", value.musicKey)
            put("encryptUin", value.encryptUin)
            put("loginType", value.loginType)
            put("openId", value.openId)
            put("accessToken", value.accessToken)
            put("refreshToken", value.refreshToken)
            put("refreshKey", value.refreshKey)
            put("unionId", value.unionId)
            put("expiredAt", value.expiredAt)
            put("keyExpiresIn", value.keyExpiresIn)
            put("musicKeyCreateTime", value.musicKeyCreateTime)
        }.toString().toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Android Keystore keys generated with randomized encryption enabled must
        // choose the GCM IV itself. Passing an app-generated IV makes A306 reject
        // the operation with "Caller-provided IV not permitted".
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv ?: error("Keystore did not return an AES-GCM IV")
        val encrypted = cipher.doFinal(json)
        prefs.edit().putString("blob", Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)).apply()
    }

    fun load(): QqCredential? = runCatching {
        val encoded = prefs.getString("blob", null) ?: return null
        val blob = Base64.decode(encoded, Base64.NO_WRAP)
        require(blob.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        val json = JSONObject(String(cipher.doFinal(blob.copyOfRange(12, blob.size)), StandardCharsets.UTF_8))
        QqCredential(
            musicId = json.getLong("musicId"),
            stringMusicId = json.getString("stringMusicId"),
            musicKey = json.getString("musicKey"),
            encryptUin = json.optString("encryptUin"),
            loginType = json.optInt("loginType"),
            openId = json.optString("openId"),
            accessToken = json.optString("accessToken"),
            refreshToken = json.optString("refreshToken"),
            refreshKey = json.optString("refreshKey"),
            unionId = json.optString("unionId"),
            expiredAt = json.optLong("expiredAt"),
            keyExpiresIn = json.optLong("keyExpiresIn"),
            musicKeyCreateTime = json.optLong("musicKeyCreateTime"),
        )
    }.getOrNull()

    fun clear() {
        prefs.edit().remove("blob").apply()
    }

    /** Emits only the active account ID, never the encrypted blob or any credential. */
    fun observeAccount(): Flow<Long?> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().map { load()?.musicId }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
            alias,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }
}
