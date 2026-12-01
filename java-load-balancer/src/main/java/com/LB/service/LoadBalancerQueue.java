package com.LB.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.LB.model.QueuedRequest;

/**
 * Bounded FIFO queue for requests waiting for backend capacity.
 *
 * Requests are processed in the order they are accepted.
 * The queue does not select servers or execute HTTP requests.
 */
@Component
@Getter
public class LoadBalancerQueue {

    private final ArrayBlockingQueue<QueuedRequest> queue;
    private final int capacity;

    public LoadBalancerQueue(
            @Value("${load-balancer.queue.capacity:1000}") int capacity) {

        if (capacity <= 0) {
            throw new IllegalArgumentException(
                    "Queue capacity must be greater than zero");
        }

        this.capacity = capacity;
        this.queue = new ArrayBlockingQueue<>(capacity);
    }

    /**
     * Adds a request to the queue without blocking.
     *
     * @return true if accepted, false if the queue is full
     */
    public boolean enqueue(QueuedRequest request) {
        return queue.offer(request);
    }

    /**
     * Retrieves and removes the oldest waiting request.
     */
    public QueuedRequest poll() {
        return queue.poll();
    }

    /**
     * Retrieves and removes the oldest request, waiting up to the given timeout.
     */
    public QueuedRequest poll(long timeout, TimeUnit unit)
            throws InterruptedException {
        return queue.poll(timeout, unit);
    }

    /**
     * Returns the oldest request without removing it.
     */
    public QueuedRequest peek() {
        return queue.peek();
    }

    /**
     * Removes a specific request if it is still waiting in the queue.
     */
    public boolean remove(QueuedRequest request) {
        return queue.remove(request);
    }

    /**
     * Returns the current number of waiting requests.
     */
    public int size() {
        return queue.size();
    }

    /**
     * Returns the number of free positions in the queue.
     */
    public int remainingCapacity() {
        return queue.remainingCapacity();
    }

    /**
     * Indicates whether the queue currently contains no requests.
     */
    public boolean isEmpty() {
        return queue.isEmpty();
    }

    /**
     * Returns a FIFO snapshot of the currently waiting requests.
     *
     * This snapshot is intended for monitoring. It does not modify the queue.
     */
    public List<QueuedRequest> getSnapshot() {
        return new ArrayList<>(queue);
    }
}