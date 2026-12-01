package com.LB.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;
import com.LB.loadbalancer.strategy.LoadBalancingStrategy;
import com.LB.model.QueuedRequest;
import com.LB.model.Server;

class RequestAdmissionCoordinatorTest {

    private LoadBalancerQueue queue;
    private ServerPool serverPool;
    private LoadBalancingStrategyFactory strategyFactory;
    private LoadBalancingStrategy strategy;
    private RequestAdmissionCoordinator coordinator;

    private Server server;

    @BeforeEach
    void setUp() {
        queue = new LoadBalancerQueue(2);

        serverPool = mock(ServerPool.class);
        strategyFactory = mock(LoadBalancingStrategyFactory.class);
        strategy = mock(LoadBalancingStrategy.class);

        // Server with capacity for 2 concurrent requests.
        server = new Server("http://server-1", true, 1, 2);

        when(strategyFactory.getStrategy()).thenReturn(strategy);
        when(serverPool.getAvailableServers()).thenReturn(List.of(server));

        // Select the first server that has not already been attempted.
        when(strategy.selectServer(anyList(), anyList()))
                .thenAnswer(invocation -> {
                    List<Server> servers = invocation.getArgument(0);
                    List<String> excluded = invocation.getArgument(1);

                    return servers.stream()
                            .filter(s -> !excluded.contains(s.getUrl()))
                            .findFirst()
                            .orElse(null);
                });

        coordinator = new RequestAdmissionCoordinator(
                queue,
                serverPool,
                strategyFactory,
                5000L
        );
    }

    @Test
    void shouldAssignRequestImmediatelyWhenCapacityIsAvailable() {
        QueuedRequest request = new QueuedRequest("/first");

        RequestAdmissionCoordinator.AdmissionResult result =
                coordinator.admit(request);

        assertEquals(
                RequestAdmissionCoordinator.AdmissionStatus.ASSIGNED,
                result.status()
        );

        assertSame(request, result.request());
        assertSame(server, result.server());
        assertEquals(1, server.getMetrics().getActiveRequests());
        assertTrue(queue.isEmpty());
    }

    @Test
    void newRequestShouldNotBypassExistingQueuedRequests() {
        QueuedRequest olderRequest = new QueuedRequest("/older");
        QueuedRequest newRequest = new QueuedRequest("/new");

        // Simulate an older request already waiting.
        assertTrue(queue.enqueue(olderRequest));

        RequestAdmissionCoordinator.AdmissionResult result =
                coordinator.admit(newRequest);

        assertEquals(
                RequestAdmissionCoordinator.AdmissionStatus.QUEUED,
                result.status()
        );

        // Older request must remain at the head.
        assertSame(olderRequest, queue.peek());

        assertEquals(2, queue.size());
        assertEquals(0, server.getMetrics().getActiveRequests());
    }

    @Test
    void shouldQueueRequestWhenAllServersAreAtCapacity() {
        QueuedRequest request = new QueuedRequest("/queued");

        // Fill the server's capacity before the request arrives.
        assertTrue(server.tryReserveRequest());
        assertTrue(server.tryReserveRequest());

        RequestAdmissionCoordinator.AdmissionResult result =
                coordinator.admit(request);

        assertEquals(
                RequestAdmissionCoordinator.AdmissionStatus.QUEUED,
                result.status()
        );

        assertSame(request, queue.peek());
        assertEquals(2, server.getMetrics().getActiveRequests());
    }

    @Test
    void shouldRejectRequestWhenQueueIsFull() {
        QueuedRequest first = new QueuedRequest("/first");
        QueuedRequest second = new QueuedRequest("/second");
        QueuedRequest rejected = new QueuedRequest("/third");

        // Fill server capacity.
        assertTrue(server.tryReserveRequest());
        assertTrue(server.tryReserveRequest());

        // Fill the queue.
        assertTrue(queue.enqueue(first));
        assertTrue(queue.enqueue(second));

        RequestAdmissionCoordinator.AdmissionResult result =
                coordinator.admit(rejected);

        assertEquals(
                RequestAdmissionCoordinator.AdmissionStatus.REJECTED,
                result.status()
        );

        assertEquals(2, queue.size());
        assertSame(first, queue.peek());

        assertTrue(rejected.getResponse().isCompletedExceptionally());
    }

    @Test
    void shouldDispatchOldestQueuedRequestWhenCapacityAvailable() {
        QueuedRequest first = new QueuedRequest("/first");
        QueuedRequest second = new QueuedRequest("/second");

        assertTrue(queue.enqueue(first));
        assertTrue(queue.enqueue(second));

        RequestAdmissionCoordinator.DispatchAssignment assignment =
                coordinator.dispatchNext();

        assertNotNull(assignment);

        assertSame(first, assignment.request());
        assertSame(server, assignment.server());

        // The oldest request was removed after capacity was reserved.
        assertSame(second, queue.peek());
        assertEquals(1, queue.size());

        assertEquals(1, server.getMetrics().getActiveRequests());
    }

    @Test
    void shouldKeepQueuedRequestWhenNoCapacityIsAvailable() {
        QueuedRequest waitingRequest = new QueuedRequest("/waiting");

        assertTrue(queue.enqueue(waitingRequest));

        // Fill all server slots.
        assertTrue(server.tryReserveRequest());
        assertTrue(server.tryReserveRequest());

        RequestAdmissionCoordinator.DispatchAssignment assignment =
                coordinator.dispatchNext();

        assertNull(assignment);

        // The request must not be lost.
        assertSame(waitingRequest, queue.peek());
        assertEquals(1, queue.size());
        assertEquals(2, server.getMetrics().getActiveRequests());
    }

    @Test
    void shouldReturnNullWhenQueueIsEmpty() {
        RequestAdmissionCoordinator.DispatchAssignment assignment =
                coordinator.dispatchNext();

        assertNull(assignment);
        assertTrue(queue.isEmpty());
        assertEquals(0, server.getMetrics().getActiveRequests());
    }
}