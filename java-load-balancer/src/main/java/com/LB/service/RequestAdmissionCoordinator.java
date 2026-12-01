package com.LB.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;
import com.LB.loadbalancer.strategy.LoadBalancingStrategy;
import com.LB.model.QueuedRequest;
import com.LB.model.Server;

/**
 * Controls request admission and dispatching for the load balancer.
 *
 * This component is responsible for:
 * - Assigning available backend capacity to incoming requests.
 * - Maintaining FIFO ordering for queued requests.
 * - Rejecting requests when the bounded queue is full.
 * - Expiring requests that wait longer than the configured timeout.
 * - Reserving backend capacity before removing queued requests.
 *
 * HTTP forwarding is intentionally handled outside this component.
 */
@Component
public class RequestAdmissionCoordinator {

    private final Object admissionLock = new Object();

    private final LoadBalancerQueue requestQueue;
    private final ServerPool serverPool;
    private final LoadBalancingStrategyFactory strategyFactory;

    private final long queueTimeoutMs;

    private final ScheduledExecutorService timeoutScheduler =
            Executors.newSingleThreadScheduledExecutor();

    private final Map<QueuedRequest, ScheduledFuture<?>> timeoutTasks =
            new HashMap<>();

    public RequestAdmissionCoordinator(
            LoadBalancerQueue requestQueue, ServerPool serverPool,
            LoadBalancingStrategyFactory strategyFactory,
            @Value("${load-balancer.queue.timeout-ms:5000}") long queueTimeoutMs) {

        if (queueTimeoutMs <= 0) {
            throw new IllegalArgumentException("Queue timeout must be greater than zero");
        }

        this.requestQueue = requestQueue;
        this.serverPool = serverPool;
        this.strategyFactory = strategyFactory;
        this.queueTimeoutMs = queueTimeoutMs;
    }

    /**
     * Determines whether an incoming request can be assigned immediately
     * or must wait behind previously queued requests.
     */
    public AdmissionResult admit(QueuedRequest request) {

        synchronized (admissionLock) {

            // Preserve FIFO ordering by preventing new requests from
            // bypassing requests that are already waiting.
            if (!requestQueue.isEmpty()) {
                return enqueueRequest(request);
            }

            // The queue is empty, so the request can try to reserve
            // backend capacity immediately.
            Server server = reserveServer();

            if (server != null) {
                return AdmissionResult.assigned(request, server);
            }

            // No backend capacity is available, so the request must wait.
            return enqueueRequest(request);
        }
    }

    /**
     * Attempts to reserve capacity on an available backend server.
     *
     * Each server is attempted at most once. Capacity reservation is
     * atomic, preventing concurrent requests from exceeding server limits.
     */
    private Server reserveServer() {

        List<Server> availableServers = serverPool.getAvailableServers();

        if (availableServers.isEmpty()) {
            return null;
        }

        LoadBalancingStrategy strategy = strategyFactory.getStrategy();

        List<String> attemptedServers = new ArrayList<>();

        for (int i = 0; i < availableServers.size(); i++) {

            Server server = strategy.selectServer(
                    availableServers,
                    attemptedServers
            );

            if (server == null) {
                break;
            }

            attemptedServers.add(server.getUrl());

            if (server.tryReserveRequest()) {
                return server;
            }
        }

        return null;
    }

    /**
     * Adds a request to the bounded FIFO queue and schedules its timeout.
     *
     * If the queue is full, the request is rejected immediately.
     */
    private AdmissionResult enqueueRequest(QueuedRequest request) {

        if (!requestQueue.enqueue(request)) {

            request.getResponse().completeExceptionally(
                    new IllegalStateException("Load balancer queue is full"));

            return AdmissionResult.rejected(request);
        }

        // Schedule expiration so requests cannot wait indefinitely.
        ScheduledFuture<?> timeoutTask = timeoutScheduler.schedule(
                () -> expireRequest(request),
                queueTimeoutMs,
                TimeUnit.MILLISECONDS
        );

        timeoutTasks.put(request, timeoutTask);

        return AdmissionResult.queued(request);
    }

    /**
     * Removes a request from the queue when its waiting time expires.
     *
     * The admission lock prevents a timeout from racing with dispatch.
     * Only requests that are still queued are expired.
     */
    private void expireRequest(QueuedRequest request) {

        synchronized (admissionLock) {

            boolean removed = requestQueue.remove(request);

            if (removed) {
                timeoutTasks.remove(request);

                request.getResponse().completeExceptionally(
                        new IllegalStateException(
                                "Request timed out waiting in load balancer queue")
                );
            }
        }
    }

    /**
     * Dispatches the oldest queued request if backend capacity is available.
     *
     * Capacity is reserved before the request is removed from the queue.
     * This ensures that a request is never lost between queue removal
     * and backend assignment.
     */
    public DispatchAssignment dispatchNext() {

        synchronized (admissionLock) {

            QueuedRequest oldestRequest = requestQueue.peek();

            if (oldestRequest == null) {
                return null;
            }

            Server server = reserveServer();

            if (server == null) {
                return null;
            }

            QueuedRequest removedRequest = requestQueue.poll();

            if (removedRequest == null) {

                // Defensive rollback in case the queue head disappeared.
                server.getMetrics().cancelReservation();

                return null;
            }

            cancelTimeout(removedRequest);

            return new DispatchAssignment(removedRequest, server);
        }
    }

    /**
     * Drains queued requests while backend capacity is available.
     *
     * Each assignment reserves capacity before leaving the coordinator.
     * The caller must execute the returned requests outside the lock.
     */
    public List<DispatchAssignment> dispatchAvailable() {

        List<DispatchAssignment> assignments = new ArrayList<>();

        while (true) {

            DispatchAssignment assignment = dispatchNext();

            if (assignment == null) {
                break;
            }

            assignments.add(assignment);
        }

        return assignments;
    }

    /**
     * Cancels the timeout task for a request that has been dispatched.
     */
    private void cancelTimeout(QueuedRequest request) {

        ScheduledFuture<?> timeoutTask = timeoutTasks.remove(request);

        if (timeoutTask != null) {
            timeoutTask.cancel(false);
        }
    }

    /**
     * Returns the current number of waiting requests.
     */
    public int getQueueSize() {
        return requestQueue.size();
    }

    /**
     * Shuts down the timeout scheduler when the application is stopped.
     */
    public void shutdown() {
        timeoutScheduler.shutdown();
    }

    public enum AdmissionStatus {
        ASSIGNED,
        QUEUED,
        REJECTED
    }

    /**
     * Represents the admission decision for an incoming request.
     */
    public record AdmissionResult(
            AdmissionStatus status,
            QueuedRequest request,
            Server server) {

        public static AdmissionResult assigned(
                QueuedRequest request,
                Server server) {

            return new AdmissionResult(
                    AdmissionStatus.ASSIGNED,
                    request,
                    server
            );
        }

        public static AdmissionResult queued(QueuedRequest request) {

            return new AdmissionResult(
                    AdmissionStatus.QUEUED,
                    request,
                    null
            );
        }

        public static AdmissionResult rejected(QueuedRequest request) {

            return new AdmissionResult(
                    AdmissionStatus.REJECTED,
                    request,
                    null
            );
        }
    }

    /**
     * Represents a queued request that has reserved backend capacity
     * and is ready for execution by the load balancer service.
     */
    public record DispatchAssignment(
            QueuedRequest request,
            Server server) {
    }
}