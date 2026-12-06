package com.qingyin.a306player.qq
import java.net.URI
object QqVerificationUrlPolicy {
    fun allows(url: String): Boolean = runCatching {
        val uri=URI(url)
        val host=uri.host?.lowercase() ?: return false
        uri.scheme=="https" && uri.rawUserInfo==null && uri.port in listOf(-1,443) &&
            listOf("qq.com","tencent.com","qcloud.com").any { host==it || host.endsWith(".$it") }
    }.getOrDefault(false)
}
