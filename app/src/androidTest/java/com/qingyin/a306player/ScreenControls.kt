package com.qingyin.a306player

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry

internal object ScreenControls {
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    fun tree(): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        fun walk(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> =
            if (node == null) emptyList() else listOf(node) + (0 until node.childCount).flatMap { walk(node.getChild(it)) }
        return walk(automation.rootInActiveWindow).filter { it.isVisibleToUser }
    }

    fun named(label: String) = tree().firstOrNull { it.contentDescription?.toString() == label || it.text?.toString() == label }

    fun waitFor(label: String): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 8000
        do {
            named(label)?.let { return it }
            SystemClock.sleep(120)
        } while (SystemClock.uptimeMillis() < end)
        error("Control did not appear: $label")
    }

    fun click(label: String) {
        val button = generateSequence(waitFor(label)) { it.parent }.first { it.isClickable }
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        SystemClock.sleep(300)
    }

    fun type(value: String) {
        val node = tree().first { it.isEditable }
        check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }))
    }

    fun scrollTo(label: String, forward: Boolean = true) {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        repeat(25) {
            if (named(label) != null) return
            val list = tree().lastOrNull { it.isScrollable && it.actionList.any { a -> a.id == action } }
            if (list != null) list.performAction(action)
            SystemClock.sleep(350)
        }
        waitFor(label)
    }
}
