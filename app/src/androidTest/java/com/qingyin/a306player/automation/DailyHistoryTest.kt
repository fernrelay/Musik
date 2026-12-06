package com.qingyin.a306player.automation

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.musik.deepseek.AiPick
import com.musik.deepseek.LibrarySong
import org.junit.Assert.*
import org.junit.Test

class DailyHistoryTest {
    @Test fun historySurvivesUpgradeAndFailedGeneration() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                target.getSharedPreferences("test-daily-history", mode)
        }
        val prefs = context.getSharedPreferences(AutomationStore.PREFS, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val store = AutomationStore(context)
            assertEquals(DailySchedule(true, 12, 0, true), store.schedule)
            assertTrue(store.saveSchedule(DailySchedule(false, 6, 45, false), "saved"))
            assertEquals(DailySchedule(false, 6, 45, false), AutomationStore(context).schedule)
            val first = DailyRecommendationResult("2026-10-01", 1L, 1L, null, "test", "local", DailyRunStatus.RUNNING)
            val pick = AiPick(LibrarySong("s1", "测试曲", "艺人", "专辑", null, "local"), "推荐理由")
            assertTrue(store.claim(first))
            assertTrue(store.saveResult(first.copy(status = DailyRunStatus.SUCCESS, picks = listOf(pick),
                songKeysById = mapOf("s1" to "key1"))))
            // A V16 installation only has the latest result.
            prefs.edit().remove(AutomationStore.HISTORY + first.day).commit()
            val next = first.copy(day = "2026-10-02", startedAtMillis = 2L)
            assertTrue(store.claim(next))
            assertFalse(store.claim(next))
            assertTrue(store.saveResult(next.copy(status = DailyRunStatus.FAILED)))
            assertEquals(listOf(first.day), store.days())
            val later = next.copy(day = "2026-10-03", startedAtMillis = 3L)
            assertTrue(store.claim(later))
            assertTrue(store.saveResult(later.copy(status = DailyRunStatus.SUCCESS, picks = listOf(pick))))
            val reopened = AutomationStore(context)
            assertEquals(listOf(later.day, first.day), reopened.days())
            assertEquals("key1", reopened.forDay(first.day)?.songKeysById?.get("s1"))
            assertEquals(pick.reason, reopened.forDay(first.day)?.picks?.single()?.reason)
        } finally { prefs.edit().clear().commit() }
    }
}
