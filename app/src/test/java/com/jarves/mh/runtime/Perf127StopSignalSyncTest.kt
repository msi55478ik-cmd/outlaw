package com.jarves.mh.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CHAIN127b (root cause of the red Perf127BridgeStopDuringStartTest @b5f055ab): the stop signal of [StoppableStart] was
 * delivered by a watcher coroutine that had to be dispatched again after the cancel. When the start body held the thread
 * (or the pool was busy under load), the body could resume, fail on its next step and report that error before the
 * watcher had marked the stop, so « Arrêter » ended as « Core runtime setup is incomplete » instead of « Stopped by user ».
 *
 * Deterministic: the start runs on a single thread that the body itself holds, so no re-dispatched watcher can run before
 * the body reads the flag. The stop must be marked synchronously by the cancel itself.
 */
class Perf127StopSignalSyncTest {
    @Test
    fun theStopIsMarkedByTheCancelItselfBeforeTheBodyResumes() = runBlocking {
        val single = Executors.newSingleThreadExecutor()
        val dispatcher = single.asCoroutineDispatcher()
        try {
            val stopFlag = AtomicBoolean(false)
            val seenByBody = AtomicBoolean(false)
            val inBody = CountDownLatch(1)
            val release = CountDownLatch(1)
            val job = launch(dispatcher) {
                StoppableStart.run(onStop = { stopFlag.set(true) }) {
                    inBody.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    seenByBody.set(stopFlag.get())
                }
            }
            assertTrue("the body is running", inBody.await(10, TimeUnit.SECONDS))
            job.cancel() // « Arrêter »
            assertTrue("the cancel marked the stop at once", stopFlag.get())
            release.countDown()
            withTimeout(10_000) { job.join() }
            assertTrue("the body saw the stop when it resumed", seenByBody.get())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun aFinishedStartNeverFiresStopEvenWhenCancelledAfterwards() = runBlocking {
        val stops = AtomicInteger(0)
        val done = CountDownLatch(1)
        val job = launch(kotlinx.coroutines.Dispatchers.Default) {
            StoppableStart.run(onStop = { stops.incrementAndGet() }) { }
            done.countDown()
            kotlinx.coroutines.awaitCancellation()
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        job.cancel()
        withTimeout(10_000) { job.join() }
        assertEquals(0, stops.get())
    }
}
