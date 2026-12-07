
package com.LB.logging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.LB.model.QueuedRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class StructuredEventLogger {

    private static final Logger log = LoggerFactory.getLogger("LOAD_BALANCER_EVENTS");

    private final ObjectMapper objectMapper;

    public StructuredEventLogger(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void logEvent(String eventType, QueuedRequest request, Map<String, Object> details) {
        Map<String, Object> event = new LinkedHashMap<>();

        event.put("timestamp", Instant.now().toString());
        event.put("eventType", eventType);
        event.put("requestId", request != null ? request.getRequestId() : null);
        event.put("path", request != null ? request.getPath() : null);

        event.putAll(details);

        try {
            log.info(objectMapper.writeValueAsString(event));
        } catch (Exception ex) {
            log.error("Failed to serialize structured event", ex);
        }
    }
}
