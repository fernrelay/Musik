package com.qingyin.a306player.qq

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.UiAppearance
import com.qingyin.a306player.ui.glass.PodGlassView
import com.qingyin.a306player.ui.glass.GlassTokens

/** Keep Tencent's challenge at its native viewport width in its own WebView process. */
class QqCaptchaActivity : Activity() {
    companion object { private var storageInitialized=false }
    private var web:WebView?=null
    private fun dp(n:Int)=(resources.displayMetrics.density*n+.5f).toInt()
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val url=intent.getStringExtra("verificationUrl").orEmpty()
        if(!QqVerificationUrlPolicy.allows(url)) { finish();return }
        if(!storageInitialized) { WebView.setDataDirectorySuffix("qq-verification");storageInitialized=true }
        val root=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setBackgroundColor(getColor(R.color.background))}
        fun textButton(label:String,action:()->Unit)=Button(this).apply {
            text=label;isAllCaps=false;textSize=15f;setTextColor(GlassTokens.accentArgb(context))
            background=PodGlassView.panelStates(context);minHeight=dp(48);setOnClickListener {action()}
        }
        val bar=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(4),dp(8),dp(4))}
        bar.addView(TextView(this).apply {
            PodGlassView.styleHeaderButton(this,R.drawable.ic_glass_back,"返回登录")
            setOnClickListener {finish()}
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        bar.addView(TextView(this).apply {text="QQ 音乐安全验证";textSize=18f;setTypeface(typeface,android.graphics.Typeface.BOLD)
            setPadding(dp(8),0,0,0);setTextColor(getColor(R.color.text_primary))},LinearLayout.LayoutParams(0,-2,1f))
        val menu=TextView(this).apply { PodGlassView.styleHeaderButton(this,R.drawable.ic_glass_more,"验证页选项") }
        bar.addView(menu,LinearLayout.LayoutParams(dp(48),dp(48)));root.addView(bar)
        val progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal)
        root.addView(progress,LinearLayout.LayoutParams(-1,dp(2)))
        val hint=TextView(this).apply {text="请按页面提示完成验证";textSize=14f;setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(16),dp(6),dp(16),dp(6));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        root.addView(hint)
        val browser=WebView(this);web=browser
        browser.settings.apply {
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;setSupportMultipleWindows(false);useWideViewPort=true
        }
        val footer=LinearLayout(this).apply {setPadding(dp(12),dp(6),dp(12),dp(8))}
        val done=textButton("已完成，获取短信") {setResult(RESULT_OK);finish()}
        footer.addView(done,LinearLayout.LayoutParams(-1,-2))
        fun failure(message:String) {hint.text=message;done.isEnabled=false;progress.visibility=View.INVISIBLE}
        browser.webViewClient=object:WebViewClient() {
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                val blocked=!QqVerificationUrlPolicy.allows(request.url.toString())
                if(blocked && request.isForMainFrame) hint.text="未打开此跳转。可从右上角选择在浏览器验证。"
                return blocked
            }
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError) {
                if(request.isForMainFrame) failure("验证页未加载。请检查网络，点右上角重试。")
            }
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:WebResourceResponse) {
                if(request.isForMainFrame) failure("验证页暂不可用。请点右上角重试。")
            }
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:SslError) {
                handler.cancel();failure("未能建立安全连接。请返回后重试。")
            }
        }
        browser.webChromeClient=object:WebChromeClient() {
            override fun onPermissionRequest(request:PermissionRequest) {request.deny()}
            override fun onProgressChanged(view:WebView,n:Int) {progress.progress=n;progress.visibility=if(n<100) View.VISIBLE else View.INVISIBLE}
        }
        menu.setOnClickListener {
            PopupMenu(this,menu).apply {
                this.menu.add(0,1,0,"重新加载");this.menu.add(0,2,1,"在浏览器验证")
                setOnMenuItemClickListener {item->
                    if(item.itemId==1) {done.isEnabled=true;hint.text="请按页面提示完成验证";browser.loadUrl(url)}
                    else try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))); done.isEnabled=true }
                    catch(_:android.content.ActivityNotFoundException) {hint.text="未找到浏览器。"}
                    true
                };show()
            }
        }
        root.addView(browser,LinearLayout.LayoutParams(-1,0,1f));root.addView(footer)
        setContentView(root);UiAppearance.window(this,root,fullscreen=false,horizontalDp=0);browser.loadUrl(url)
    }
    override fun onDestroy() {
        web?.let { it.stopLoading();(it.parent as? ViewGroup)?.removeView(it); it.destroy() };web=null
        super.onDestroy()
    }
}
