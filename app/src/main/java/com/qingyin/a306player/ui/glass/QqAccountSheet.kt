package com.qingyin.a306player.ui.glass

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.ai.AiChatMemory
import com.qingyin.a306player.qq.*
import com.qingyin.a306player.ui.PlaybackActivity
import com.qingyin.qqmusic.*
import kotlinx.coroutines.*

private enum class AccountPage { Account, Login, Quality, SignOut }

@Composable
internal fun QqAccountSheet(owner: Long?, dismiss: () -> Unit) {
    val context = LocalContext.current
    val vault = remember(context) { QqCredentialVault(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(AccountPage.Account) }
    var quality by remember { mutableStateOf(QqPlaybackPreferences.quality(context)) }
    var lossless by remember { mutableStateOf(QqPlaybackPreferences.losslessOnly(context)) }
    var message by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val back = { if (page == AccountPage.Account) dismiss() else if (!working) page = AccountPage.Account }

    when (page) {
        AccountPage.Login -> QqLoginForm(vault, back) {
            page = AccountPage.Account
            message = "已登录"
        }
        AccountPage.Quality -> FullFrostedDialog("播放音质", back) {
            QqFileType.entries.forEach { option ->
                ChoiceButton(option.displayName, selected = quality == option) {
                    quality = option
                    lossless = lossless && option == QqFileType.FLAC
                    QqPlaybackPreferences.setQuality(context, quality, lossless)
                    page = AccountPage.Account
                }
            }
        }
        AccountPage.SignOut -> FullFrostedDialog("退出 QQ 音乐账号", back) {
            Text("将清除此账号在本机缓存的 QQ 歌单信息。", color = LocalGlassPalette.current.secondary, fontSize = 14.sp)
            DialogAction("取消", Modifier.fillMaxWidth(), enabled = !working) { back() }
            DialogAction("确认退出", Modifier.fillMaxWidth(), enabled = !working && owner != null) {
                val account = owner ?: return@DialogAction
                working = true
                scope.launch {
                    try {
                        (context.findHostActivity() as? PlaybackActivity)?.stopQqPlayback(account)
                        withContext(NonCancellable + Dispatchers.IO) {
                            check(vault.load()?.musicId == account)
                            QqLibraryDatabase.get(context).snapshots().clear(account)
                            QqPresentation.clear(context, account)
                            vault.clear()
                        }
                        AiChatMemory.clear()
                        message = "已退出账号"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { message = "未能完成退出，请重试" }
                    finally { working = false; page = AccountPage.Account }
                }
            }
        }
        AccountPage.Account -> FullFrostedDialog("QQ 音乐账号", back) {
            Text(message.ifBlank { if (owner == null) "未登录" else "已连接 QQ 音乐" },
                color = LocalGlassPalette.current.secondary, fontSize = 14.sp)
            if (owner != null) {
                DialogAction("播放音质 · ${quality.displayName}", Modifier.fillMaxWidth()) { page = AccountPage.Quality }
                Box(Modifier.fillMaxWidth()) {
                    DialogAction("仅播放无损", Modifier.fillMaxWidth().semantics {
                        toggleableState = ToggleableState(lossless)
                    }, selected = lossless) {
                        lossless = !lossless
                        if (lossless) quality = QqFileType.FLAC
                        QqPlaybackPreferences.setQuality(context, quality, lossless)
                    }
                    if (lossless) Icon(
                        painterResource(com.qingyin.a306player.R.drawable.ic_glass_check), null,
                        Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).size(20.dp),
                        tint = LocalGlassPalette.current.accent
                    )
                }
                DialogAction("播放页 / 队列", Modifier.fillMaxWidth()) {
                    context.startActivity(Intent(context, NowPlayingActivity::class.java))
                }
            }
            DialogAction(if (owner == null) "登录 QQ 音乐" else "重新登录", Modifier.fillMaxWidth(), selected = owner == null) {
                message = ""; page = AccountPage.Login
            }
            if (owner != null) DialogAction("退出账号", Modifier.fillMaxWidth()) { page = AccountPage.SignOut }
        }
    }
}

@Composable
private fun QqLoginForm(vault: QqCredentialVault, back: () -> Unit, loggedIn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var issuedFor by remember { mutableStateOf<PlainPhoneNumber?>(null) }
    var challengeFor by remember { mutableStateOf<PlainPhoneNumber?>(null) }
    var busy by remember { mutableStateOf(false) }
    var cooldown by remember { mutableIntStateOf(0) }
    var deadline by rememberSaveable { mutableLongStateOf(0L) }
    var message by remember { mutableStateOf("使用 QQ 音乐绑定的大陆手机号。") }
    val activity = context.findHostActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        val alreadySecure = (window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!alreadySecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    LaunchedEffect(deadline) {
        do {
            cooldown = ((deadline - SystemClock.elapsedRealtime() + 999L) / 1000L).coerceAtLeast(0).toInt()
            if (cooldown > 0) delay(500)
        } while (cooldown > 0)
    }
    var sendAfterChallenge by remember { mutableStateOf(false) }
    val captcha = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        sendAfterChallenge = result.resultCode == Activity.RESULT_OK && challengeFor?.digits == phone
        challengeFor = null
        if (!sendAfterChallenge) message = "可重新获取短信验证码。"
    }
    fun send(afterChallenge: Boolean) {
        if (busy || cooldown > 0) return
        val number = runCatching { PlainPhoneNumber(phone) }.getOrNull()
        if (number == null) { message = "请输入正确的大陆手机号"; return }
        busy = true
        issuedFor = null
        code = ""
        scope.launch {
            try {
                val response = withContext(Dispatchers.IO) { QqRuntime.client(context).sendSms(number) }
                when (response.event) {
                    QqSmsEvent.SENT -> {
                        issuedFor = number
                        deadline = SystemClock.elapsedRealtime() + 60_000L
                        cooldown = 60
                        message = "短信已发送，请输入最新验证码"
                    }
                    QqSmsEvent.RATE_LIMITED -> message = "发送频率受限，请稍后再试"
                    QqSmsEvent.CAPTCHA_REQUIRED -> {
                        val url = response.securityUrl?.toString()
                        if (!afterChallenge && url != null && QqVerificationUrlPolicy.allows(url)) {
                            challengeFor = number
                            captcha.launch(Intent(context, QqCaptchaActivity::class.java).putExtra("verificationUrl", url))
                        } else message = "暂时无法完成安全验证，请稍后再试"
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "验证码发送失败，请稍后重试" }
            finally { busy = false }
        }
    }
    LaunchedEffect(sendAfterChallenge) {
        if (sendAfterChallenge) { sendAfterChallenge = false; send(true) }
    }
    FullFrostedDialog("登录 QQ 音乐", back) {
        Text(message, color = LocalGlassPalette.current.secondary, fontSize = 14.sp)
        DialogInput(phone, { phone = it.filter(Char::isDigit).take(11); issuedFor = null; code = "" },
            "手机号", keyboard = KeyboardType.Phone, enabled = !busy)
        DialogInput(code, { code = it.filter(Char::isDigit).take(8) }, "短信验证码", keyboard = KeyboardType.Number, enabled = !busy)
        DialogAction(if (cooldown > 0) "${cooldown} 秒后重新获取" else "获取验证码", Modifier.fillMaxWidth(),
            enabled = !busy && cooldown == 0 && phone.length == 11) { send(false) }
        DialogAction("登录", Modifier.fillMaxWidth(), selected = true,
            enabled = !busy && issuedFor?.digits == phone && code.length in 4..8) {
            val number = issuedFor ?: return@DialogAction
            val digits = code
            busy = true
            scope.launch {
                try {
                    val changed = withContext(Dispatchers.IO) {
                        val credential = QqRuntime.client(context).loginWithSms(number, digits)
                        val old = vault.load()?.musicId
                        vault.save(credential)
                        old != credential.musicId
                    }
                    if (changed) AiChatMemory.clear()
                    loggedIn()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { message = "登录失败，请检查验证码后重试" }
                finally { busy = false }
            }
        }
    }
}
