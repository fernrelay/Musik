package com.qingyin.a306player.ai

import android.os.Bundle
import android.text.InputType
import android.view.*
import android.widget.*
import com.musik.deepseek.DeepSeekClient
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.*
import kotlinx.coroutines.*

class AiSettingsActivity:PlaybackActivity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private lateinit var keyInput:EditText
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val prefs=AiPreferences(this)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(8),0,dp(8),0) }
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text="‹"; textSize=24f; gravity=Gravity.CENTER; contentDescription="返回"
            setTextColor(getColor(R.color.text_primary)); isClickable=true; isFocusable=true
            UiAppearance.actionFeedback(this); setOnClickListener { finish() }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(TextView(this).apply {
            text="AI 设置"; textSize=16f; setTextColor(getColor(R.color.text_primary))
            setTypeface(typeface,android.graphics.Typeface.BOLD); maxLines=1
        },LinearLayout.LayoutParams(0,-2,1f))
        root.addView(header,LinearLayout.LayoutParams(-1,dp(48)))
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        fun note(text:String)=TextView(this).apply { this.text=text; textSize=12f; setTextColor(getColor(R.color.text_secondary)); setPadding(dp(4),dp(10),dp(4),dp(10)) }
        body.addView(note("使用你自己的 DeepSeek API Key。仅在此设备输入一次，API 按官方账户用量计费。"))
        keyInput=EditText(this).apply {
            tag="ai-key"; hint=if(prefs.configured) "已保存 · 留空保留现有 Key" else "粘贴 DeepSeek API Key"
            textSize=13f; minHeight=dp(48); maxLines=1; setSingleLine(true)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled=false; importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        body.addView(keyInput,LinearLayout.LayoutParams(-1,dp(52)))
        body.addView(note("普通指令与翻译 · Flash 轻度\n歌曲手记与歌词检索 · Flash Max"))
        body.addView(note("开启后，你发送的聊天内容和按需查询到的歌曲标题、歌手、专辑、时长会发送至 DeepSeek。不会发送音频、封面、文件路径。风格判断基于元数据，可能有误。"))
        val consent=CheckBox(this).apply { tag="ai-consent"; text="允许发送上述信息用于 AI 小助手"; textSize=12f; minHeight=dp(48); isChecked=prefs.consent }
        body.addView(consent)
        val status=note(if(prefs.configured) "Key 已加密保存在本机" else "尚未配置")
        val save=PodMenuRow(this).apply { tag="ai-save"; bind("保存",icon="✓",accessory="") }
        save.setOnClickListener {
            val value=keyInput.text.toString().trim()
            if(value.isEmpty() && !prefs.configured) { status.text="请先输入 API Key"; return@setOnClickListener }
            if(value.isNotEmpty() && (value.length !in 16..512 || value.any { it.isWhitespace() || it.isISOControl() })) {
                status.text="Key 格式不正确，请从官方平台完整复制"; return@setOnClickListener
            }
            save.isEnabled=false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { if(value.isNotEmpty()) prefs.saveKey(value) }
                    prefs.consent=consent.isChecked
                    if(!prefs.consent) AiChatMemory.clear()
                    keyInput.text.clear(); finish()
                } catch(e:CancellationException) { throw e } catch(_:Exception) { status.text="无法保存 Key，请重试" }
                finally { save.isEnabled=true }
            }
        }
        body.addView(save); body.addView(status)
        body.addView(PodMenuRow(this).apply {
            bind("移除 Key 与对话",icon="×",accessory="")
            setOnClickListener {
                showPodChoices("移除 AI 配置",listOf("取消","移除 Key 并关闭信息共享")) {
                    if(it==1) { prefs.clear(); AiChatMemory.clear(); keyInput.text.clear(); consent.isChecked=false; status.text="已移除"; keyInput.hint="粘贴 DeepSeek API Key" }
                }
            }
        })
        root.addView(ScrollView(this).apply { addView(body) },LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
    }
    override fun onStop() { keyInput.text.clear(); super.onStop() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
