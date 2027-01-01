package com.lw5.opc

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetSocketAddress

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun permissions() {
        val requested = app.packageManager.getPackageInfo(app.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(requested.any { it.endsWith("EXTERNAL_STORAGE") || it.endsWith("POST_NOTIFICATIONS") })
    }

    // Simulate denied external storage without touching an existing user's configuration.
    private fun isolated(dir: File) = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir() = dir
        override fun getExternalFilesDir(type: String?): File? = throw SecurityException("unavailable")
    }

    @Test fun externalStorageDenied() {
        val dir = File(app.cacheDir, "storage-test").apply { mkdirs() }
        try {
            val store = ConfigStore(isolated(dir))
            assertNull(store.read())
            val fake = RouterConfig("127.0.0.1", "mock", "test", 42201)
            store.save(fake)
            assertEquals(fake, store.read())
        } finally { dir.deleteRecursively() }
    }

    @Test fun mockRouter() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mock") == "true")
        val dir = File(app.cacheDir, "router-test").apply { mkdirs() }
        val context = isolated(dir)
        try {
            runBlocking {
                Router.save(context, RouterConfig("127.0.0.1", "mock", "test", 42201))
                assertEquals(Status.STOPPED, Router.state.value.status)
                for (target in listOf(Status.RUNNING, Status.STOPPED)) {
                    Router.toggle(context, Router.state.value.status)
                    Router.toggle(context)
                    withTimeout(12000) { Router.busy.first { !it } }
                    assertEquals(target, Router.state.value.status)
                }
                for (mode in listOf(Mode.UP, Mode.DOWN)) {
                    val result = withContext(Dispatchers.IO) {
                        IperfClient(InetSocketAddress("127.0.0.1", 42202), 1).run(mode)
                    }
                    assertTrue(result.mbps > 0)
                }
            }
        } finally { dir.deleteRecursively() }
    }
}
