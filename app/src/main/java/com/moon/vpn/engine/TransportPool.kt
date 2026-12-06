package com.moon.vpn.engine

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps a few TLS + WebSocket transports fully handshaked and idle, so a new TCP flow from the
 * phone does not have to pay for TCP + TLS + WebSocket-upgrade round trips before its first byte.
 *
 * Facebook / Instagram open many short parallel connections for video segments; without warm
 * transports every one of them waits several round trips, which shows up as stalls and glitches.
 * TikTok uses a few long connections, which is why it never suffered from this.
 *
 * The proxy request header (Trojan / VLESS / VMess destination) is sent only when a transport is
 * taken from the pool, so a warm transport can serve any destination.
 *
 * Idle transports are kept for a very short time because v2ray/xray servers close connections that
 * do not send their request header within ~4 seconds.
 */
object TransportPool {
    private const val MAX_IDLE_AGE_MS = 3_000L
    private const val TARGET_IDLE = 3
    private const val ACTIVE_WINDOW_MS = 20_000L

    private class Entry(val client: TrojanWebSocketClient, val createdAtMs: Long)

    private class Bucket(@Volatile var factory: () -> TrojanWebSocketClient) {
        val idle = ArrayDeque<Entry>()
        val pending = AtomicInteger(0)

        @Volatile
        var lastUseMs: Long = 0L
    }

    private val buckets = ConcurrentHashMap<String, Bucket>()

    private val executor = Executors.newCachedThreadPool(object : ThreadFactory {
        private val counter = AtomicInteger(0)
        override fun newThread(r: Runnable): Thread {
            return Thread(r, "moon-pool-${counter.incrementAndGet()}").apply { isDaemon = true }
        }
    })

    /**
     * Returns a ready transport. Uses a warm one when available, otherwise connects on the calling
     * thread. Either way, schedules a background refill so the next flow finds a warm transport.
     */
    fun acquire(
        key: String,
        readTimeoutMs: Int,
        factory: () -> TrojanWebSocketClient
    ): TrojanWebSocketClient {
        val bucket = buckets.computeIfAbsent(key) { Bucket(factory) }
        bucket.factory = factory
        bucket.lastUseMs = System.currentTimeMillis()

        var taken: TrojanWebSocketClient? = null
        val now = System.currentTimeMillis()
        synchronized(bucket.idle) {
            while (bucket.idle.isNotEmpty()) {
                val entry = bucket.idle.pollFirst() ?: break
                if (now - entry.createdAtMs <= MAX_IDLE_AGE_MS && entry.client.isUsable()) {
                    taken = entry.client
                    break
                }
                entry.client.close()
            }
        }

        val client = taken
        refill(bucket)
        if (client != null) {
            client.setReadTimeout(readTimeoutMs)
            return client
        }
        val fresh = factory()
        fresh.setReadTimeout(readTimeoutMs)
        return fresh
    }

    private fun refill(bucket: Bucket) {
        while (true) {
            val idleCount = synchronized(bucket.idle) { bucket.idle.size }
            val pendingNow = bucket.pending.get()
            if (idleCount + pendingNow >= TARGET_IDLE) return
            if (!bucket.pending.compareAndSet(pendingNow, pendingNow + 1)) continue
            try {
                executor.execute {
                    try {
                        val client = bucket.factory()
                        val entry = Entry(client, System.currentTimeMillis())
                        var accepted = false
                        synchronized(bucket.idle) {
                            if (bucket.idle.size < TARGET_IDLE + 2) {
                                bucket.idle.addLast(entry)
                                accepted = true
                            }
                        }
                        if (!accepted) client.close()
                    } catch (_: Throwable) {
                        // Network may be down; the next acquire() will connect on demand and report errors.
                    } finally {
                        bucket.pending.decrementAndGet()
                    }
                }
            } catch (_: Throwable) {
                bucket.pending.decrementAndGet()
                return
            }
        }
    }

    /** Called periodically: drops stale transports and tops up buckets that were used recently. */
    fun maintain() {
        val now = System.currentTimeMillis()
        for ((key, bucket) in buckets) {
            synchronized(bucket.idle) {
                val it = bucket.idle.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (now - entry.createdAtMs > MAX_IDLE_AGE_MS || !entry.client.isUsable()) {
                        it.remove()
                        entry.client.close()
                    }
                }
            }
            if (now - bucket.lastUseMs <= ACTIVE_WINDOW_MS) {
                refill(bucket)
            } else if (synchronized(bucket.idle) { bucket.idle.isEmpty() } && bucket.pending.get() == 0) {
                buckets.remove(key, bucket)
            }
        }
    }

    fun clear() {
        for ((_, bucket) in buckets) {
            synchronized(bucket.idle) {
                bucket.idle.forEach { it.client.close() }
                bucket.idle.clear()
            }
        }
        buckets.clear()
    }
}
