package com.morphix.data.youtube

import kotlin.test.assertFailsWith
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InFlightCoalescerTest {

    @Test
    fun `concurrent callers share one load`() = runTest {
        var loads = 0
        val gate = CompletableDeferred<Unit>()
        val coalescer = InFlightCoalescer<String, Int>(backgroundScope)
        val first = async {
            coalescer.run("v1") {
                loads++
                gate.await()
                7
            }
        }
        val second = async {
            coalescer.run("v1") {
                loads++
                gate.await()
                7
            }
        }
        runCurrent()
        assertEquals(1, loads)

        gate.complete(Unit)
        assertEquals(7, first.await())
        assertEquals(7, second.await())
        assertEquals(1, loads)
    }

    @Test
    fun `different keys do not share`() = runTest {
        var loads = 0
        val coalescer = InFlightCoalescer<String, String>(backgroundScope)
        val a = async {
            coalescer.run("a") {
                loads++
                "A"
            }
        }
        val b = async {
            coalescer.run("b") {
                loads++
                "B"
            }
        }
        assertEquals("A", a.await())
        assertEquals("B", b.await())
        assertEquals(2, loads)
    }

    @Test
    fun `a failure reaches every waiter and the next call loads again`() = runTest {
        var loads = 0
        supervisorScope {
            val coalescer = InFlightCoalescer<String, Int>(this)
            val first = async {
                coalescer.run("v1") {
                    loads++
                    error("extraction failed")
                }
            }
            val second = async {
                coalescer.run("v1") {
                    loads++
                    error("extraction failed")
                }
            }
            assertFailsWith<IllegalStateException> { first.await() }
            assertFailsWith<IllegalStateException> { second.await() }
            assertEquals(1, loads)

            val retry = async {
                coalescer.run("v1") {
                    loads++
                    3
                }
            }
            assertEquals(3, retry.await())
            assertEquals(2, loads)
        }
    }

    @Test
    fun `cancelling one waiter does not cancel the result for another`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        val coalescer = InFlightCoalescer<String, Int>(backgroundScope)
        val first = async {
            coalescer.run("v1") {
                loads++
                gate.await()
                5
            }
        }
        val second = async {
            coalescer.run("v1") {
                loads++
                gate.await()
                5
            }
        }
        runCurrent()
        first.cancel()
        gate.complete(Unit)
        assertEquals(5, second.await())
        assertEquals(1, loads)
        assertTrue(first.isCancelled)
    }
}
