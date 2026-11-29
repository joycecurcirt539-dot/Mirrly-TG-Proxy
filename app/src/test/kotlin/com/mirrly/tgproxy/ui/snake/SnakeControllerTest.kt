package com.mirrly.tgproxy.ui.snake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class SnakeControllerTest {

    @Test
    fun evolveAndResetClearsDeathAndResetsBody() {
        val controller = SnakeController(gridWidth = 10, gridHeight = 10)
        controller.wallsKill = true

        var died = false
        for (i in 0 until 30) {
            if (controller.step(SnakeDir.RIGHT, isAi = false) == 2) {
                died = true
                break
            }
        }
        assertTrue("Snake should die when hitting lethal boundary", died)
        assertTrue(controller.getState().isDead)

        val genBefore = controller.getState().generation
        val afterRetry = controller.evolveAndReset(evolve = false)
        assertFalse(afterRetry.isDead)
        assertEquals(0, afterRetry.score)
        assertEquals(genBefore, afterRetry.generation)
        assertEquals(3, afterRetry.bodyCoords.size)

        val afterEvolve = controller.evolveAndReset(evolve = true)
        assertFalse(afterEvolve.isDead)
        assertEquals(0, afterEvolve.score)
        assertEquals(genBefore + 1, afterEvolve.generation)
        assertEquals(3, afterEvolve.bodyCoords.size)
    }

    @Test
    fun concurrentStepAndResetRemainThreadSafe() {
        val controller = SnakeController(gridWidth = 20, gridHeight = 30)
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(4)
        val failure = AtomicReference<Throwable?>(null)

        repeat(4) { workerIdx ->
            pool.submit {
                try {
                    for (iter in 0 until 200) {
                        when ((iter + workerIdx) % 3) {
                            0 -> controller.step(SnakeDir.RIGHT, isAi = true)
                            1 -> controller.getState()
                            else -> if (iter % 20 == 0) {
                                controller.evolveAndReset(evolve = true)
                            } else {
                                controller.reset()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    latch.countDown()
                }
            }
        }

        latch.await()
        pool.shutdownNow()
        val thrown = failure.get()
        assertEquals("Unexpected thread-safety failure: ${thrown?.stackTraceToString()}", null, thrown)
    }
}
