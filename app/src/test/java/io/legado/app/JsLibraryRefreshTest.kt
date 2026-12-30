package io.legado.app

import io.legado.app.data.entities.BookSource
import io.legado.app.model.JsScopeBridge
import io.legado.app.model.SharedJsScope
import io.legado.app.model.withJsLibraryRequest
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class JsLibraryRefreshTest {
    @get:Rule val files = TemporaryFolder()

    private val oldGet = JsScopeBridge.cacheGet
    private val oldPut = JsScopeBridge.cachePut
    private val oldRemove = JsScopeBridge.cacheRemove
    private val oldDownload = JsScopeBridge.download
    private val url = "https://refresh.test/lib.js"
    private val source = BookSource(
        bookSourceName = "刷新", bookSourceUrl = "https://refresh.test",
        jsLib = """{"lib":"$url"}"""
    )
    private val alias = source.copy(jsLib = """{"alias":"$url"}""")
    private val disk get() = files.root.resolve(MD5Utils.md5Encode(url))

    @Before
    fun installFileCache() {
        JsScopeBridge.cacheGet = { files.root.resolve(it).takeIf { file -> file.exists() }?.readText() }
        JsScopeBridge.cachePut = { key, value -> files.root.resolve(key).writeText(value) }
        JsScopeBridge.cacheRemove = { files.root.resolve(it).delete() }
    }

    @After
    fun restoreBridge() {
        try {
            SharedJsScope.remove(source.jsLib)
            SharedJsScope.remove(alias.jsLib)
        } finally {
            JsScopeBridge.cacheGet = oldGet
            JsScopeBridge.cachePut = oldPut
            JsScopeBridge.cacheRemove = oldRemove
            JsScopeBridge.download = oldDownload
        }
    }

    @Test
    fun refreshFromJsInvalidatesSharedUrlButPreservesCurrentRequest() = runBlocking {
        var downloads = 0
        JsScopeBridge.download = { "var version = 'v${++downloads}';" }
        assertEquals("v1", alias.evalJS("version"))
        withJsLibraryRequest(source) {
            val context = currentCoroutineContext()
            assertEquals("v1", source.evalJS("source.refreshJSLib(); version", context))
            assertFalse(disk.exists())
            assertEquals("v2", alias.evalJS("version"))
            assertEquals("v1", source.evalJS("version", context))
        }
        assertEquals("v2", source.evalJS("version"))
        assertEquals(2, downloads)
    }

    @Test
    fun coldRefreshRemovesOnlyRemoteFilesEvenWithoutCompiledEntry() {
        val second = "https://refresh.test/second.js"
        val secondFile = files.root.resolve(MD5Utils.md5Encode(second))
        val unrelated = files.newFile(MD5Utils.md5Encode("https://other.test/lib.js"))
        disk.writeText("old")
        secondFile.writeText("old")
        SharedJsScope.remove("{invalid:}")
        SharedJsScope.remove("function inline() {}")
        assertTrue(disk.exists())
        SharedJsScope.remove("""{"a":"$url","b":"$second","skip":"relative.js"}""")
        assertFalse(disk.exists())
        assertFalse(secondFile.exists())
        assertTrue(unrelated.exists())
    }

    @Test
    fun pendingDownloadCannotRepopulateInvalidatedDiskEntry() = runBlocking {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val downloads = AtomicInteger()
        JsScopeBridge.download = {
            if (downloads.incrementAndGet() == 1) {
                started.countDown()
                check(resume.await(10, TimeUnit.SECONDS))
                "var version = 'old';"
            } else "var version = 'new';"
        }
        val pending = async(Dispatchers.IO) { source.evalJS("version") }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            source.refreshJSLib()
        } finally {
            resume.countDown()
        }
        assertEquals("old", pending.await())
        assertFalse(disk.exists())
        assertEquals("new", source.evalJS("version"))
        assertEquals(2, downloads.get())
    }
}
