
package com.LB.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class ServerMetricsTest {

    @Test
    void shouldReserveCapacityWhenAvailable() {
        ServerMetrics metrics = new ServerMetrics();

        assertTrue(metrics.tryRequestStarted(3));
        assertEquals(1, metrics.getActiveRequests());
    }

    @Test
    void shouldRejectReservationWhenCapacityReached() {
        ServerMetrics metrics = new ServerMetrics();

        assertTrue(metrics.tryRequestStarted(2));
        assertTrue(metrics.tryRequestStarted(2));

        assertFalse(metrics.tryRequestStarted(2));
        assertEquals(2, metrics.getActiveRequests());
    }

    @Test
    void concurrentRequestsShouldNeverExceedCapacity() throws InterruptedException {
        ServerMetrics metrics = new ServerMetrics();

        int capacity = 100;
        int totalThreads = 1000;

        ExecutorService executor = Executors.newFixedThreadPool(100);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch finishLatch = new CountDownLatch(totalThreads);

        AtomicInteger successfulReservations = new AtomicInteger();

        for (int i = 0; i < totalThreads; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();

                    if (metrics.tryRequestStarted(capacity)) {
                        successfulReservations.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    finishLatch.countDown();
                }
            });
        }

        startLatch.countDown();

        assertTrue(finishLatch.await(10, TimeUnit.SECONDS));

        executor.shutdown();

        assertEquals(capacity, successfulReservations.get());
        assertEquals(capacity, metrics.getActiveRequests());
        assertEquals(capacity, metrics.getTotalRequests());
    }
}
