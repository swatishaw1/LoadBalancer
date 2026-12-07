
package com.LB.model;

import lombok.Data;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Data
public class QueuedRequest {

    private final String requestId;
    private final String path;
    private final CompletableFuture<String> response;
    private final long enqueueTime;

    public QueuedRequest(String path) {
        this.requestId = UUID.randomUUID().toString();
        this.path = path;
        this.response = new CompletableFuture<>();
        this.enqueueTime = System.nanoTime();
    }
}