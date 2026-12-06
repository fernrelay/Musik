package com.qingyin.a306player.qq

import com.qingyin.a306player.PodHomeActivity

/** Compatibility entry for the registered component. The home screen owns its navigation and dock. */
class QqVerificationActivity : PodHomeActivity() {
    override val entry get() = Entry.Account
}
