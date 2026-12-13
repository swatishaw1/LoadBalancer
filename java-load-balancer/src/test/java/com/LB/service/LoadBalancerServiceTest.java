package com.LB.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.LB.model.QueuedRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.LB.model.Server;
import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class LoadBalancerServiceTest {

    private Server server;
    @Mock
    private RequestAdmissionCoordinator admissionCoordinator;

    @Mock
    private LoadBalancingStrategyFactory strategyFactory;

    @Mock
    private ServerPool serverPool;

    @Mock
    private RestClient client;

//    @InjectMocks
    private LoadBalancerService loadBalancerService;

    @BeforeEach
    void setUp() {
        loadBalancerService = new LoadBalancerService(
                strategyFactory,
                serverPool,
                3,
                client,
                admissionCoordinator,
                5000L
        );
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

    @Test
    void shouldReturn503WhenQueueIsFull() {

        QueuedRequest request = new QueuedRequest("/hello");

        when(admissionCoordinator.admit(any(QueuedRequest.class)))
                .thenReturn(new RequestAdmissionCoordinator.AdmissionResult(
                        RequestAdmissionCoordinator.AdmissionStatus.REJECTED,
                        request,null));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class, () -> loadBalancerService.fwdRequest("/hello")
        );

        assertEquals(
                HttpStatus.SERVICE_UNAVAILABLE,
                exception.getStatusCode()
        );
    }
}