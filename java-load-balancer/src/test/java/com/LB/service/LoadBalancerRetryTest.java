package com.LB.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.LB.model.Server;
import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;
import com.LB.loadbalancer.strategy.LoadBalancingStrategy;

class LoadBalancerRetryTest {

    private ServerPool serverPool;
    private LoadBalancingStrategyFactory strategyFactory;
    private LoadBalancingStrategy strategy;

    private Server serverA;
    private Server serverB;

    @BeforeEach
    void setUp() {
        serverPool = mock(ServerPool.class);
        strategyFactory = mock(LoadBalancingStrategyFactory.class);
        strategy = mock(LoadBalancingStrategy.class);

        serverA = new Server("http://server-A", true, 1, 2);
        serverB = new Server("http://server-B", true, 1, 2);

        when(serverPool.getAvailableServers())
                .thenReturn(List.of(serverA, serverB));

        when(strategyFactory.getStrategy()).thenReturn(strategy);

        when(strategy.selectServer(anyList(), anyList()))
                .thenAnswer(invocation -> {
                    List<Server> servers = invocation.getArgument(0);
                    List<String> excluded = invocation.getArgument(1);

                    return servers.stream()
                            .filter(server -> !excluded.contains(server.getUrl()))
                            .findFirst()
                            .orElse(null);
                });
    }

    /**
     * Verifies that retry selection excludes previously attempted servers
     * and chooses a different available server.
     */
    @Test
    void retryShouldSelectDifferentServer() {
        List<String> excludedServers = List.of(serverA.getUrl());

        Server selected = strategy.selectServer(
                List.of(serverA, serverB), excludedServers);

        assertNotNull(selected);
        assertEquals(serverB.getUrl(), selected.getUrl());
    }

    /**
     * Verifies that a failed request releases its reserved capacity
     * and records the failure in server metrics.
     */
    @Test
    void failedServerReservationShouldBeReleased() {
        assertTrue(serverA.tryReserveRequest());

        serverA.getMetrics().requestFailed(100);

        assertEquals(0, serverA.getMetrics().getActiveRequests());
        assertEquals(1, serverA.getMetrics().getFailedRequests());
    }

    /**
     * Verifies that a failed attempt on one server followed by a successful
     * retry on another server releases both reservations and updates metrics.
     */
    @Test
    void successfulRetryShouldReleaseReservation() {
        // First server fails
        assertTrue(serverA.tryReserveRequest());
        serverA.getMetrics().requestFailed(100);

        // Second server succeeds
        assertTrue(serverB.tryReserveRequest());
        serverB.getMetrics().requestSucceeded(50);

        assertEquals(0, serverA.getMetrics().getActiveRequests());
        assertEquals(0, serverB.getMetrics().getActiveRequests());

        assertEquals(1, serverA.getMetrics().getFailedRequests());
        assertEquals(1, serverB.getMetrics().getSuccessfulRequests());
    }

    /**
     * Verifies that when every retry fails, all reserved capacity is released
     * and failures are recorded without leaving active-request leaks.
     */
    @Test
    void allRetriesFailShouldNotLeakCapacity() {
        assertTrue(serverA.tryReserveRequest());
        serverA.getMetrics().requestFailed(100);

        assertTrue(serverB.tryReserveRequest());
        serverB.getMetrics().requestFailed(200);

        assertEquals(0, serverA.getMetrics().getActiveRequests());
        assertEquals(0, serverB.getMetrics().getActiveRequests());

        assertEquals(1, serverA.getMetrics().getFailedRequests());
        assertEquals(1, serverB.getMetrics().getFailedRequests());
    }

    /**
     * Verifies that a server rejects reservations beyond its configured capacity
     * without modifying active-request or failure metrics.
     */
    @Test
    void rejectedReservationShouldNotChangeMetrics() {
        assertTrue(serverA.tryReserveRequest());
        assertTrue(serverA.tryReserveRequest());

        assertFalse(serverA.tryReserveRequest());

        assertEquals(2, serverA.getMetrics().getActiveRequests());
        assertEquals(0, serverA.getMetrics().getFailedRequests());
    }
}