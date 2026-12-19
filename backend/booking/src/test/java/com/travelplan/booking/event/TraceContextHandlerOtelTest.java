package com.travelplan.booking.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/**
 * The handler with the real OpenTelemetry tracer and W3C propagator (the same
 * bridge the app uses), not mocks: what Tempo receives for a consumed message.
 */
class TraceContextHandlerOtelTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String PARENT_SPAN_ID = "b7ad6b7169203331";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-" + PARENT_SPAN_ID + "-01";

    private final List<SpanData> exported = new CopyOnWriteArrayList<>();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .addSpanProcessor(SimpleSpanProcessor.create(new CollectingExporter(exported))).build();
    private final io.opentelemetry.api.trace.Tracer otelTracer = provider.get("test");
    private final OtelTracer tracer = new OtelTracer(otelTracer, new OtelCurrentTraceContext(), event -> {
    });
    private final OtelPropagator propagator = new OtelPropagator(
            ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otelTracer);
    private final TraceContextHandler handler = new TraceContextHandler(tracer, propagator);

    @AfterEach
    void closeProvider() {
        provider.close();
    }

    @Test
    void consumerSpanIsAChildOfTheTraceparentSpan() {
        Span span = handler.continueTrace(message(TRACEPARENT));
        handler.startAndCleanup(span, () -> {
        });

        SpanData consumer = onlyExportedSpan();
        assertThat(consumer.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(consumer.getParentSpanId()).isEqualTo(PARENT_SPAN_ID);
        assertThat(consumer.getKind()).isEqualTo(SpanKind.CONSUMER);
        assertThat(consumer.getName()).isEqualTo("rabbitmq.consume");
    }

    /** OTel's own handling of a malformed header: a new root span, no exception. */
    @ParameterizedTest
    @ValueSource(strings = {"not-a-valid-traceparent", "00-00000000000000000000000000000000-0000000000000000-01",
            "ff-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"})
    void malformedTraceparentStartsANewRootSpan(String header) {
        Span span = handler.continueTrace(message(header));
        handler.startAndCleanup(span, () -> {
        });

        SpanData consumer = onlyExportedSpan();
        assertThat(consumer.getParentSpanContext().isValid()).isFalse();
        assertThat(consumer.getTraceId()).isNotEqualTo(TRACE_ID);
        assertThat(consumer.getSpanContext().isValid()).isTrue();
    }

    @Test
    void failingOperationMarksTheConsumerSpanAsFailedAndClosesTheScope() {
        Span span = handler.continueTrace(message(TRACEPARENT));
        IllegalArgumentException failure = new IllegalArgumentException("travel.deleted without eventId");

        assertThatThrownBy(() -> handler.startAndCleanup(span, () -> {
            throw failure;
        })).isSameAs(failure);

        SpanData consumer = onlyExportedSpan();
        assertThat(consumer.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(consumer.getEvents()).anySatisfy(event -> assertThat(event.getName()).isEqualTo("exception"));
        assertThat(consumer.getParentSpanId()).isEqualTo(PARENT_SPAN_ID);
        assertThat(tracer.currentSpan()).isNull();
    }

    private SpanData onlyExportedSpan() {
        assertThat(exported).hasSize(1);
        return exported.getFirst();
    }

    private static Message message(String traceparent) {
        MessageProperties properties = new MessageProperties();
        properties.setHeader("traceparent", traceparent);
        return new Message("{}".getBytes(StandardCharsets.UTF_8), properties);
    }

    /**
     * Keeps ended spans in memory (opentelemetry-sdk-testing is not a dependency).
     */
    private record CollectingExporter(List<SpanData> spans) implements SpanExporter {

        @Override
        public CompletableResultCode export(Collection<SpanData> batch) {
            spans.addAll(batch);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
