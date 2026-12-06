package com.qingyin.a306player.ui
import org.junit.Assert.*
import org.junit.Test
import com.qingyin.a306player.qq.QqVerificationUrlPolicy
class QqVerificationPolicyTest {
    @Test fun trustedHttpsOnly() {
        assertTrue(QqVerificationUrlPolicy.allows("https://ssl.captcha.qq.com/test"))
        listOf("http://qq.com","https://qq.com.evil.test","https://qq.com@evil.test","file:///data/local/a","javascript:alert(1)","https://qq.com:8080/a","https://evil.test@qq.com").forEach { assertFalse(it,QqVerificationUrlPolicy.allows(it)) }
    }
}
