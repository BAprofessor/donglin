package com.donglin.tabletennis.common;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnowflakeIdGeneratorTest {

    @Test
    void concurrentGenerationIsUniqueAndPositive() throws Exception {
        SnowflakeIdGenerator generator = new SnowflakeIdGenerator(1, 1);
        int threads = 8;
        int perThread = 1250;
        int total = threads * perThread;

        Set<Long> ids = ConcurrentHashMap.newKeySet(total);
        AtomicInteger threadSeq = new AtomicInteger(1);
        ThreadFactory factory = r -> new Thread(r, "snowflake-test-" + threadSeq.getAndIncrement());
        ExecutorService pool = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(threads), factory);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    startLatch.await();
                    long prev = 0;
                    for (int i = 0; i < perThread; i++) {
                        long id = generator.nextId();
                        assertTrue(id > prev, "ID 必须单调递增");
                        prev = id;
                        ids.add(id);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        assertTrue(doneLatch.await(15, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(total, ids.size());
    }
}
