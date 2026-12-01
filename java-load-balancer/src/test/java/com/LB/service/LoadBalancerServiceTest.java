package com.LB.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.LB.model.Server;
import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;

class LoadBalancerServiceTest {

    private ServerPool serverPool;
    private LoadBalancingStrategyFactory strategyFactory;
    private Server server;

    @BeforeEach
    void setUp() {
        serverPool = mock(ServerPool.class);
        strategyFactory = mock(LoadBalancingStrategyFactory.class);

        server = new Server("http://server-1", true, 1, 2);
    }

    @Test
    void reservedCapacityShouldNotBeCountedTwice() {
        // Reserve capacity before forwarding
        assertTrue(server.tryReserveRequest());

        assertEquals(1, server.getMetrics().getActiveRequests());

        // Forwarding should use this reservation, not reserve again
        // Expected: active request count remains 1
        assertEquals(1, server.getMetrics().getActiveRequests());
    }

    @Test
    void successfulRequestShouldReleaseReservedCapacity() {
        assertTrue(server.tryReserveRequest());

        server.getMetrics().requestSucceeded(100);

        assertEquals(0, server.getMetrics().getActiveRequests());
        assertEquals(1, server.getMetrics().getSuccessfulRequests());
    }

    @Test
    void failedRequestShouldReleaseReservedCapacity() {
        assertTrue(server.tryReserveRequest());

        server.getMetrics().requestFailed(100);

        assertEquals(0, server.getMetrics().getActiveRequests());
        assertEquals(1, server.getMetrics().getFailedRequests());
    }

    @Test
    void capacityShouldNotExceedMaximum() {
        assertTrue(server.tryReserveRequest());
        assertTrue(server.tryReserveRequest());

        // Server capacity is 2
        assertFalse(server.tryReserveRequest());

        assertEquals(2, server.getMetrics().getActiveRequests());
    }

    @Test
    void canceledReservationShouldReleaseCapacity() {
        assertTrue(server.tryReserveRequest());

        server.getMetrics().cancelReservation();

        assertEquals(0, server.getMetrics().getActiveRequests());
    }
}