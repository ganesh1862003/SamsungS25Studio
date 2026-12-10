package com.s25studio.engine.color

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Splits pixel work across the CPU cores (the S25's Snapdragon 8 Elite for Galaxy has 8: two
 * prime and six performance cores). Pure JVM so the engine stays testable off-device; the core
 * count comes from the runtime, never a hardcoded device value.
 */
object Parallel {
    val cores: Int get() = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    /** Runs [body] for every task index in 0 until [tasks] on up to [threads] threads (the caller is one). */
    fun forEach(tasks: Int, threads: Int = cores, body: (Int) -> Unit) {
        val n = minOf(tasks, threads)
        if (n <= 1) { for (t in 0 until tasks) body(t); return }
        val next = AtomicInteger(0)
        val error = AtomicReference<Throwable?>(null)
        val worker = Runnable {
            try {
                while (error.get() == null) {
                    val t = next.getAndIncrement()
                    if (t >= tasks) break
                    body(t)
                }
            } catch (e: Throwable) { error.compareAndSet(null, e) }
        }
        val helpers = List(n - 1) { Thread(worker, "s25-render-$it").apply { isDaemon = true; start() } }
        worker.run()
        helpers.forEach { it.join() }
        error.get()?.let { throw it }
    }

    /** Splits 0 until [size] into contiguous ranges and runs [body] on each in parallel. */
    fun forRanges(size: Int, threads: Int = cores, minChunk: Int = 1, body: (from: Int, to: Int) -> Unit) {
        if (size <= 0) return
        val chunks = minOf(threads * 4, (size + minChunk - 1) / minChunk).coerceAtLeast(1)
        val step = (size + chunks - 1) / chunks
        forEach(chunks, threads) { c ->
            val a = c * step; val b = minOf(size, a + step)
            if (a < b) body(a, b)
        }
    }
}
