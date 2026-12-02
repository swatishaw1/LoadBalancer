package com.LB.model;

import lombok.Data;

@Data
public class Server {

	private String url;
	private volatile boolean healthy;
	private int weight;
	private int capacity;
	private final ServerMetrics metrics = new ServerMetrics();

	public Server(String url, boolean healthy) {
		this.url = url;
		this.healthy = healthy;
	}

	public Server(String url, boolean healthy, int weight) {
		this(url,healthy);
		this.weight = weight;
	}

	public Server(String url, boolean healthy, int weight, int capacity) {
		this(url,healthy,weight);
		this.capacity = capacity;
	}

	public double getUtilization() {
		if (capacity <= 0) {
			return 0.0;
		}

		return (double) metrics.getActiveRequests() / capacity;
	}

	public boolean tryReserveRequest() {
		return metrics.tryRequestStarted(capacity);
	}

}
