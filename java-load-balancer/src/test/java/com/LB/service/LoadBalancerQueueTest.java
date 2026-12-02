
package com.LB.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import com.LB.model.QueuedRequest;

class LoadBalancerQueueTest {

    @Test
    void shouldEnqueueRequest() {
        LoadBalancerQueue queue = new LoadBalancerQueue(3);
        QueuedRequest request = new QueuedRequest("/hi");

        assertTrue(queue.enqueue(request));
        assertEquals(1, queue.size());
    }

    @Test
    void shouldMaintainFifoOrder() {
        LoadBalancerQueue queue = new LoadBalancerQueue(3);

        QueuedRequest first = new QueuedRequest("/first");
        QueuedRequest second = new QueuedRequest("/second");
        QueuedRequest third = new QueuedRequest("/third");

        assertTrue(queue.enqueue(first));
        assertTrue(queue.enqueue(second));
        assertTrue(queue.enqueue(third));

        assertSame(first, queue.poll());
        assertSame(second, queue.poll());
        assertSame(third, queue.poll());

        assertTrue(queue.isEmpty());
    }

    @Test
    void shouldRejectRequestWhenQueueIsFull() {
        LoadBalancerQueue queue = new LoadBalancerQueue(2);

        assertTrue(queue.enqueue(new QueuedRequest("/first")));
        assertTrue(queue.enqueue(new QueuedRequest("/second")));

        assertFalse(queue.enqueue(new QueuedRequest("/third")));

        assertEquals(2, queue.size());
    }

    @Test
    void shouldReturnNullWhenPollingEmptyQueue() {
        LoadBalancerQueue queue = new LoadBalancerQueue(2);

        assertNull(queue.poll());
        assertTrue(queue.isEmpty());
    }

    @Test
    void shouldTrackSizeAndRemainingCapacity() {
        LoadBalancerQueue queue = new LoadBalancerQueue(3);

        assertEquals(0, queue.size());
        assertEquals(3, queue.remainingCapacity());

        queue.enqueue(new QueuedRequest("/first"));
        queue.enqueue(new QueuedRequest("/second"));

        assertEquals(2, queue.size());
        assertEquals(1, queue.remainingCapacity());

        queue.poll();

        assertEquals(1, queue.size());
        assertEquals(2, queue.remainingCapacity());
    }

    @Test
    void shouldAllowEnqueueAfterPolling() {
        LoadBalancerQueue queue = new LoadBalancerQueue(1);

        assertTrue(queue.enqueue(new QueuedRequest("/first")));
        assertFalse(queue.enqueue(new QueuedRequest("/second")));

        queue.poll();

        assertTrue(queue.enqueue(new QueuedRequest("/second")));
        assertEquals(1, queue.size());
    }

    @Test
    void shouldRejectInvalidCapacity() {
        assertThrows(IllegalArgumentException.class,
                () -> new LoadBalancerQueue(0));

        assertThrows(IllegalArgumentException.class,
                () -> new LoadBalancerQueue(-1));
    }
}
