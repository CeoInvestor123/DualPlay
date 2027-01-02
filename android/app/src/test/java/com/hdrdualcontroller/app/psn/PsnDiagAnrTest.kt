package com.hdrdualcontroller.app.psn

import android.app.Application
import android.os.Looper
import android.os.StrictMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PsnDiagAnrTest {
    @Test fun mainLoggerDoesNotWaitForTwoMegabyteExport() {
        val context = RuntimeEnvironment.getApplication()
        assertSame(Looper.getMainLooper(), Looper.myLooper())
        val legacy = File(context.filesDir, PsnDiag.FILE_NAME)
        val output = File(context.cacheDir, "psn-anr-export.txt")
        val pool = Executors.newSingleThreadExecutor()
        val initialized = CountDownLatch(1)
        try {
            legacy.bufferedWriter().use { out ->
                repeat(34_000) { out.appendLine("legacy diagnostics authorization: Bearer privateRegressionToken 12345") }
            }
            assertTrue(legacy.length() > 2_000_000)
            PsnDiag.init(context)
            // Warm up the producer path before the timed concurrent calls.
            repeat(20) { PsnDiag.log("warmup") }
            val export = pool.submit<Boolean> {
                initialized.countDown()
                PsnDiag.export(context, output)
            }
            assertTrue(initialized.await(5, TimeUnit.SECONDS))
            assertFalse("export should still be processing the large log", export.isDone)
            val oldPolicy = StrictMode.getThreadPolicy()
            val timings = ArrayList<Long>()
            try {
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads().detectDiskWrites().penaltyDeath().build())
                repeat(100) {
                    val start = System.nanoTime()
                    PsnDiag.log("main producer $it")
                    timings += System.nanoTime() - start
                }
            } finally { StrictMode.setThreadPolicy(oldPolicy) }
            // Allow isolated CI scheduler preemptions, but sustained calls must
            // remain under 5ms and cannot wait on the export's regex work.
            assertTrue("p95 producer latency: ${timings.sorted()[94]} ns", timings.sorted()[94] < 5_000_000L)
            assertTrue(export.get(60, TimeUnit.SECONDS))
            val report = output.readText()
            assertFalse(report.contains("privateRegressionToken"))
            assertTrue(report.contains("legacy diagnostics"))
            assertTrue(pool.submit<Boolean> { PsnDiag.export(context, output) }.get(60, TimeUnit.SECONDS))
            assertTrue(output.readText().contains("main producer 99"))
        } finally {
            pool.shutdownNow()
            legacy.delete()
            output.delete()
        }
    }
}
