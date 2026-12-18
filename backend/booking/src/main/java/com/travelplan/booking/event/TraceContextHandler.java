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
        try {
            Span.Builder extracted = propagator.extract(headers, Map::get);
            if (extracted == null || extracted == Span.Builder.NOOP) {
                return startIndependentConsumerSpan();
            }
            return extracted.name("rabbitmq.consume").kind(Span.Kind.CONSUMER).start();
        } catch (RuntimeException _) {
            return startIndependentConsumerSpan();
        }
    }

    void startAndCleanup(Span span, Runnable operation) {
        if (span == null) {
            operation.run();
            return;
        }

        try (Tracer.SpanInScope scope = tracer.withSpan(span)) {
            operation.run();
        } finally {
            span.end();
        }
    }

    private Span startIndependentConsumerSpan() {
        Span.Builder builder = tracer.spanBuilder();
        if (builder == null) {
            return Span.NOOP;
        }
        return builder
                .setNoParent()
                .name("rabbitmq.consume")
                .kind(Span.Kind.CONSUMER)
                .start();
    }
}
