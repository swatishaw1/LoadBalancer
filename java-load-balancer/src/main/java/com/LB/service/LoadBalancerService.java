package com.LB.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.LB.circuitbreaker.CircuitBreaker;
import com.LB.loadbalancer.factory.LoadBalancingStrategyFactory;
import com.LB.loadbalancer.strategy.LoadBalancingStrategy;
import com.LB.model.QueuedRequest;
import com.LB.model.Server;
import com.LB.model.ServerMetrics;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoadBalancerService {

	private final int MAX_ATTEMPTS;
	private final long queueTimeoutMs;

	private final LoadBalancingStrategyFactory strategyFactory;
	private final ServerPool serverPool;
	private final RequestAdmissionCoordinator admissionCoordinator;
	private final RestClient client;

	private final ExecutorService queueExecutor = Executors.newCachedThreadPool();

	@Autowired
	LoadBalancerService(
			LoadBalancingStrategyFactory strategyFactory, ServerPool serverPool,
			@Value("${load-balancer.max-attempts:2}") int maxAttempts,
			RestClient client, RequestAdmissionCoordinator admissionCoordinator,
			@Value("${load-balancer.queue.timeout-ms:5000}") long queueTimeoutMs) {

		this.strategyFactory = strategyFactory;
		this.serverPool = serverPool;
		this.MAX_ATTEMPTS = maxAttempts;
		this.client = client;
		this.admissionCoordinator = admissionCoordinator;
		this.queueTimeoutMs = queueTimeoutMs;
	}

	/**
	 * Admits an incoming request and either executes it immediately or waits
	 * for its queued execution to complete.
	 */
	public String fwdRequest(String path) {
		QueuedRequest request = new QueuedRequest(path);
		RequestAdmissionCoordinator.AdmissionResult result = admissionCoordinator.admit(request);

		return switch (result.status()) {
			case ASSIGNED -> executeAssignedRequest(request, result.server());

			case QUEUED -> awaitQueuedResponse(request);

			case REJECTED -> throw new ResponseStatusException(
					HttpStatus.SERVICE_UNAVAILABLE,
					"Load balancer queue is full"
			);
		};
	}

	/**
	 * Waits for a queued request to be dispatched and completed.
	 */
	private String awaitQueuedResponse(QueuedRequest request) {

		try {
			return request.getResponse().get(queueTimeoutMs + 1000, TimeUnit.MILLISECONDS);
		} catch (Exception ex) {
			throw new RuntimeException("Queued request could not be completed", ex);
		}
	}

	/**
	 * Executes a reserved request, updates metrics, releases capacity,
	 * and triggers dispatch of waiting requests.
	 */
	private String executeAssignedRequest(QueuedRequest request, Server initiallyAssignedServer) {

		try {
			return executeWithRetry(request.getPath(), initiallyAssignedServer);
		} finally {
			dispatchQueuedRequests();
		}
	}

	/**
	 * Executes the HTTP request using the assigned server and retries
	 * on other servers when a backend failure occurs.
	 */
	private String executeWithRetry(String path, Server initiallyAssignedServer) {

		List<String> attemptedServers = new ArrayList<>();
		List<Server> availableServers = serverPool.getAvailableServers();
		LoadBalancingStrategy strategy = strategyFactory.getStrategy();
		Server currentServer = initiallyAssignedServer;

		int attempts = 0;
		int maxAttempts = Math.min(MAX_ATTEMPTS, availableServers.size());

		while (currentServer != null && attempts < maxAttempts) {
			attemptedServers.add(currentServer.getUrl());
			attempts++;

			CircuitBreaker circuitBreaker = serverPool.getCircuitBreaker(currentServer);

			if (!circuitBreaker.requestAllowed()) {
				currentServer.getMetrics().cancelReservation();
				currentServer = attempts < maxAttempts
						? reserveRetryServer(availableServers, attemptedServers, strategy): null;
				continue;
			}

			ServerMetrics metrics = currentServer.getMetrics();
			long startTime = System.nanoTime();

			try {
				String response = client.get()
						.uri(currentServer.getUrl() + path)
						.retrieve()
						.body(String.class);

				long responseTimeMs = (System.nanoTime() - startTime) / 1_000_000;

				metrics.requestSucceeded(responseTimeMs);
				circuitBreaker.recordSuccess();

				return response;

			} catch (Exception ex) {

				long responseTimeMs = (System.nanoTime() - startTime) / 1_000_000;

				if (ex instanceof HttpClientErrorException clientError && isCallerFault(clientError)) {
					metrics.requestSucceeded(responseTimeMs);
					circuitBreaker.recordSuccess();
					throw clientError;
				}

				metrics.requestFailed(responseTimeMs);
				circuitBreaker.recordFailure();

				System.err.println("Backend failed: " + currentServer.getUrl());
				System.err.println("Failure reason: " + ex.getMessage());

				currentServer = attempts < maxAttempts
						? reserveRetryServer(availableServers, attemptedServers, strategy): null;
			}
		}

		throw new RuntimeException("Request failed on all eligible backend attempts");
	}

	/**
	 * Selects and reserves an unused backend for a retry.
	 */
	private Server reserveRetryServer(List<Server> availableServers,
									  List<String> attemptedServers, LoadBalancingStrategy strategy) {

		while (attemptedServers.size() < availableServers.size()) {

			Server server = strategy.selectServer(availableServers, attemptedServers);

			if (server == null) {
				return null;
			}

			if (!attemptedServers.contains(server.getUrl())) {
				attemptedServers.add(server.getUrl());

				if (server.tryReserveRequest()) {
					attemptedServers.remove(server.getUrl());
					return server;
				}
			}
		}

		return null;
	}

	/**
	 * Dispatches queued requests in FIFO order and executes each assignment
	 * asynchronously outside the admission coordinator's lock.
	 */
	private void dispatchQueuedRequests() {

		List<RequestAdmissionCoordinator.DispatchAssignment> assignments =
				admissionCoordinator.dispatchAvailable();

		for (RequestAdmissionCoordinator.DispatchAssignment assignment : assignments) {

			queueExecutor.submit(() -> {QueuedRequest queuedRequest = assignment.request();

				try {
					String response = executeWithRetry(queuedRequest.getPath(), assignment.server());
					queuedRequest.getResponse().complete(response);
				} catch (Exception ex) {
					queuedRequest.getResponse().completeExceptionally(ex);
				} finally {
					dispatchQueuedRequests();
				}
			});
		}
	}

	/**
	 * Determines whether an HTTP 4xx response is a caller fault.
	 */
	private boolean isCallerFault(HttpClientErrorException ex) {
		int status = ex.getStatusCode().value();
		return status != 408 && status != 429;
	}

	/**
	 * Shuts down the queue execution threads when the application stops.
	 */
	@PreDestroy
	public void shutdown() {
		queueExecutor.shutdown();
	}
}