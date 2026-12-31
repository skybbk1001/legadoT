package io.legado.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LargeBookSourceTest {
    @Test
    fun readAndReplaceLargeScripts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.bookSourceDao
            val key = "https://large.test"
            val script = "/*" + "中文📖".repeat(430_000) + "*/\nvar end = 1;"
            val source = BookSource(bookSourceUrl = key, bookSourceName = "大书源", mainJs = script)
            dao.insert(source)
            assertTrue(dao.getBookSourcePart(key)!!.hasJs)
            assertTrue(script == dao.getBookSource(key)!!.mainJs)
            dao.insert(source.copy(mainJs = null, jsLib = script, bookSourceName = "更新"))
            assertEquals("更新", dao.allPart.single().bookSourceName)
            assertTrue(script == dao.getBookSource(key)!!.jsLib)
            assertTrue(script == dao.all.single().jsLib)
        } finally {
            db.close()
        }
    }
}
