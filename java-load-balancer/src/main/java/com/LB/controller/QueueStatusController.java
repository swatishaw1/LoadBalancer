package com.LB.controller;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.LB.model.QueuedRequest;
import com.LB.service.LoadBalancerQueue;

/**
 * Exposes read-only queue information for monitoring and debugging.
 */
@RestController
@RequestMapping("/api/queue")
public class QueueStatusController {

    private final LoadBalancerQueue requestQueue;
    private final long queueTimeoutMs;

    public QueueStatusController(
            LoadBalancerQueue requestQueue,
            @Value("${load-balancer.queue.timeout-ms:5000}")
            long queueTimeoutMs) {

        this.requestQueue = requestQueue;
        this.queueTimeoutMs = queueTimeoutMs;
    }

    /**
     * Returns the current queue state and the requests waiting in FIFO order.
     */
    @GetMapping("/status")
    public QueueStatusResponse getQueueStatus() {

        List<QueueItem> items = requestQueue.getSnapshot()
                .stream()
                .map(this::toQueueItem)
                .toList();

        return new QueueStatusResponse(
                requestQueue.size(),
                requestQueue.getCapacity(),
                requestQueue.remainingCapacity(),
                queueTimeoutMs,
                items
        );
    }

    private QueueItem toQueueItem(QueuedRequest request) {

        long waitingMs = (System.nanoTime() - request.getEnqueueTime())
                / 1_000_000;

        return new QueueItem(
                request.getPath(),
                waitingMs
        );
    }

    public record QueueStatusResponse(
            int queueSize,
            int capacity,
            int remainingCapacity,
            long timeoutMs,
            List<QueueItem> requests
    ) {
    }

    public record QueueItem(
            String path,
            long waitingMs
    ) {
    }
}