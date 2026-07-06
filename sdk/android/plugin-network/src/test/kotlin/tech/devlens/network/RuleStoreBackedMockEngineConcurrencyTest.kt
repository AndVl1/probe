package tech.devlens.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Concurrency stress test for [RuleStoreBackedMockEngine].
 *
 * The engine is documented as lock-free and safe to call on the OkHttp
 * dispatcher / request thread (see its KDoc). [MockMatcherTest] covers the
 * single-threaded correctness of the matcher; this suite proves the engine +
 * [MockRuleStore] keep their lock-free contract under concurrent writers and
 * readers — no exceptions, no stale reads that crash resolution, no data
 * corruption of the rule list.
 *
 * The OkHttp adapter has its own adapter-level concurrency test
 * (`OkHttpAdapterContract.concurrentRules`); this test isolates the engine +
 * store so a regression in the neutral module is caught without spinning up
 * OkHttp + MockWebServer.
 */
class RuleStoreBackedMockEngineConcurrencyTest {

    @Test
    fun `concurrent writers and readers never crash and resolve stays consistent`() {
        val store = MockRuleStore()
        // Seed an initial rule so the first readers see a non-empty store.
        store.set(MockRule(id = "seed", method = null, url = "/api", status = 200, body = "seed"))
        val engine = RuleStoreBackedMockEngine(store)

        val readers = 8
        val writers = 2
        val iterations = 200
        val pool = Executors.newFixedThreadPool(readers + writers)
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val readerDone = CountDownLatch(readers)
        val writerDone = CountDownLatch(writers)

        // Writers: continuously insert / replace / remove rules.
        repeat(writers) { wIdx ->
            pool.submit {
                try {
                    repeat(iterations) { i ->
                        store.set(
                            MockRule(
                                id = "w-$wIdx-$i",
                                method = if (i % 2 == 0) null else "GET",
                                url = "/api",
                                status = 200 + (i % 10),
                                body = "v-$wIdx-$i"
                            )
                        )
                        if (i % 5 == 0) {
                            store.remove("w-$wIdx-${i - 1}")
                        }
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    writerDone.countDown()
                }
            }
        }

        // Readers: continuously resolve requests against the live store.
        repeat(readers) { rIdx ->
            pool.submit {
                try {
                    repeat(iterations) { i ->
                        val request = MockRequest(
                            method = "GET",
                            url = "https://example.com/api/users/$i"
                        )
                        // Resolution must complete without exception and yield a
                        // valid decision. A matched rule must surface its body
                        // unchanged (no torn reads of the rule list).
                        val decision = engine.resolve(request)
                        when (decision) {
                            is MockDecision.Pass -> Unit
                            is MockDecision.Respond -> {
                                val body = decision.body
                                if (body != null) {
                                    val text = body.toString(Charsets.UTF_8)
                                    assertTrue(
                                        "matched body must be a complete rule value, " +
                                            "got '$text' on reader $rIdx iter $i",
                                        text.startsWith("v-") || text == "seed"
                                    )
                                }
                                assertTrue(
                                    "status must stay within the seeded range",
                                    decision.status in 200..209
                                )
                            }
                            is MockDecision.Fail -> {
                                // No rule produces Fail in this scenario; a Fail
                                // here means a torn read corrupted the rule shape.
                                errors.add(
                                    IllegalStateException(
                                        "Unexpected Fail on reader $rIdx iter $i: ${decision.message}"
                                    )
                                )
                            }
                        }
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    readerDone.countDown()
                }
            }
        }

        assertTrue("readers timed out", readerDone.await(30, TimeUnit.SECONDS))
        assertTrue("writers timed out", writerDone.await(30, TimeUnit.SECONDS))
        pool.shutdown()

        assertEquals(
            "no reader/writer errors expected, got: ${errors.take(3)}",
            0,
            errors.size
        )

        // Final-state sanity: the store's own invariants still hold after the storm.
        val finalRules = store.list()
        assertTrue(
            "store must contain only rules with valid status (200..209) or none",
            finalRules.all { it.status == null || it.status in 200..209 }
        )
    }

    @Test
    fun `parallel resolves against an empty store all return Pass`() {
        val engine = RuleStoreBackedMockEngine(MockRuleStore())
        val n = 64
        val pool = Executors.newFixedThreadPool(n)
        val done = CountDownLatch(n)
        val passCount = AtomicInteger(0)
        val errors = AtomicInteger(0)

        repeat(n) {
            pool.submit {
                try {
                    repeat(50) {
                        if (engine.resolve(MockRequest("GET", "https://x/y")) is MockDecision.Pass) {
                            passCount.incrementAndGet()
                        }
                    }
                } catch (t: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }

        assertTrue("timed out", done.await(15, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(0, errors.get())
        assertEquals(n * 50, passCount.get())
    }
}
