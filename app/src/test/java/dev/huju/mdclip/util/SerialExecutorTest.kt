package dev.huju.mdclip.util

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialExecutorTest {
    @Test
    fun tasksRunOneAtATimeInSubmissionOrderOnAPool() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val lane = SerialExecutor(pool)
            val order = Collections.synchronizedList(ArrayList<Int>())
            val running = AtomicInteger()
            val maxRunning = AtomicInteger()
            val done = CountDownLatch(50)
            repeat(50) { index ->
                lane.execute {
                    maxRunning.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                    Thread.sleep(1)
                    order.add(index)
                    running.decrementAndGet()
                    done.countDown()
                }
            }
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertEquals((0 until 50).toList(), order)
            assertEquals(1, maxRunning.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun aFailingTaskDoesNotStallTheLane() {
        val lane = SerialExecutor { it.run() }
        val ran = AtomicInteger()
        runCatching { lane.execute { throw IllegalStateException("boom") } }
        lane.execute { ran.incrementAndGet() }
        assertEquals(1, ran.get())
    }
}
