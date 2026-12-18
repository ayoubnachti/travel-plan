package com.travelplan.booking.event;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.amqp.core.Message;
import org.springframework.stereotype.Component;

@Component
class TraceContextHandler {

    private static final String TRACEPARENT = "traceparent";

    private final Tracer tracer;
    private final Propagator propagator;

    TraceContextHandler(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    Span continueTrace(Message message) {
        Object header = message.getMessageProperties().getHeader(TRACEPARENT);
        String traceparent = header instanceof String value ? value.trim() : null;
        if (traceparent == null || traceparent.isEmpty()) {
            return startIndependentConsumerSpan();
        }

        Map<String, String> headers = new HashMap<>();
        headers.put(TRACEPARENT, traceparent);
        // OTel returns an invalid context for a malformed header, which starts a
        // new root span, so no catch is needed (checked against
        // micrometer-tracing-bridge-otel 1.8.0 / opentelemetry-api 1.68.0).
        Span.Builder extracted = propagator.extract(headers, Map::get);
        if (extracted == Span.Builder.NOOP) {
            return startIndependentConsumerSpan();
        }
        return extracted.name("rabbitmq.consume").kind(Span.Kind.CONSUMER).start();
    }

    void startAndCleanup(Span span, Runnable operation) {
        if (span == null) {
            operation.run();
            return;
        }

        Tracer.SpanInScope scope = tracer.withSpan(span);
        try {
            operation.run();
        } catch (RuntimeException e) {
            // Marks the consumer span as failed in Tempo. The listener still
            // fails, so retry and the DLQ happen as before.
            span.error(e);
            throw e;
        } finally {
            scope.close();
            span.end();
        }
    }

    private Span startIndependentConsumerSpan() {
        Span.Builder builder = tracer.spanBuilder();
        return builder.setNoParent().name("rabbitmq.consume").kind(Span.Kind.CONSUMER).start();
    }
}
