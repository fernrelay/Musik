package com.qingyin.a306player.qq

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class QqLibraryDeviceTest {
    @Test fun diskReopenAndAccountIsolation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qq-test-${UUID.randomUUID()}.db"
        var db = Room.databaseBuilder(context, QqLibraryDatabase::class.java, name).build()
        try {
            db.snapshots().save(QqSnapshot(11, "lists", "[{\"id\":1}]", 123))
            db.snapshots().save(QqSnapshot(22, "lists", "[]", 456))
            db.close()
            db = Room.databaseBuilder(context, QqLibraryDatabase::class.java, name).build()
            assertEquals("[{\"id\":1}]", db.snapshots().read(11, "lists")?.payload)
            assertEquals("[]", db.snapshots().read(22, "lists")?.payload)
            assertNull(db.snapshots().read(33, "lists"))
            db.snapshots().clear(11)
            assertNull(db.snapshots().read(11, "lists"))
            assertNotNull(db.snapshots().read(22, "lists"))
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
