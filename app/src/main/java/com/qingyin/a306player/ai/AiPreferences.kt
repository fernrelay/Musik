package com.qingyin.a306player.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.musik.deepseek.DeepSeekClient
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Separate from all music-provider credentials. Not included in Android backup. */
class AiPreferences(context:Context) {
    private val app = context.applicationContext
    private val prefs=context.getSharedPreferences("musik-ai-settings",Context.MODE_PRIVATE)
    private val file=AtomicFile(File(context.noBackupFilesDir,"deepseek-key.bin"))
    val configured:Boolean get()=file.baseFile.isFile
    var consent:Boolean
        get()=prefs.getBoolean("shareMetadata",false)
        set(value) {
            prefs.edit().putBoolean("shareMetadata",value).apply()
            com.qingyin.a306player.automation.DailyRecommendations.restore(app)
        }
    var autoLyrics: Boolean
        get() = prefs.getBoolean("autoLyrics", false)
        set(value) { prefs.edit().putBoolean("autoLyrics", value).apply() }
    val model: String get() = DeepSeekClient.DEFAULT_MODEL
    @Synchronized fun saveKey(value:String) {
        require(value.length in 16..512 && value.none { it.isWhitespace() || it.isISOControl() })
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key()) // Keystore supplies a fresh IV.
        val data=cipher.iv+cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val stream=file.startWrite()
        try { stream.write(data); file.finishWrite(stream) } catch(e:Exception) { file.failWrite(stream); throw e }
    }
    @Synchronized fun loadKey():String? {
        if(!configured) return null
        val blob=file.readFully(); require(blob.size in 29..1024)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,blob.copyOfRange(0,12)))
        return String(cipher.doFinal(blob.copyOfRange(12,blob.size)),Charsets.UTF_8)
    }
    @Synchronized fun clear() { file.delete(); consent=false; autoLyrics=false }
    private fun key():SecretKey {
        val alias="musik.deepseek.personal.aes"
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
}
