
package com.LB.model;

import lombok.Data;

import java.util.concurrent.CompletableFuture;

@Data
public class QueuedRequest {

    private final String path;
    private final CompletableFuture<String> response;
    private final long enqueueTime;

    public QueuedRequest(String path) {
        this.path = path;
        this.response = new CompletableFuture<>();
        this.enqueueTime = System.nanoTime();
    }
}