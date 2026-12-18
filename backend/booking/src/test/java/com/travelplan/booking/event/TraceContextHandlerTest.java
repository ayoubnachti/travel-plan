package com.travelplan.booking.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

class TraceContextHandlerTest {

    private final Tracer tracer = mock(Tracer.class);
    private final Propagator propagator = mock(Propagator.class);
    private final TraceContextHandler handler = new TraceContextHandler(tracer, propagator);

    @Test
    void missingTraceparentStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(null));

        assertThat(result).isSameAs(independent);
        verify(propagator, never()).extract(any(), any());
        verify(tracer, never()).currentSpan();
        verify(builder, times(1)).start();
        verify(builder).setNoParent();
    }

    @Test
    void blankTraceparentStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message("   "));

        assertThat(result).isSameAs(independent);
        verify(propagator, never()).extract(any(), any());
        verify(tracer, never()).currentSpan();
    }

    @Test
    void invalidTraceparentStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(Span.Builder.NOOP);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message("not-a-valid-traceparent"));

        assertThat(result).isSameAs(independent);
        verify(propagator).extract(any(), any());
        verify(tracer, never()).currentSpan();
    }

    @Test
    void allZeroTraceparentStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(Span.Builder.NOOP);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(
                "00-00000000000000000000000000000000-0000000000000000-01"));

        assertThat(result).isSameAs(independent);
        verify(propagator).extract(any(), any());
        verify(tracer, never()).currentSpan();
    }

    @Test
    void ffVersionTraceparentStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(Span.Builder.NOOP);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(
                "ff-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));

        assertThat(result).isSameAs(independent);
        verify(propagator).extract(any(), any());
        verify(builder).setNoParent();
    }

    @Test
    void version00WithExtraFieldsStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(Span.Builder.NOOP);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(
                "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01-extra"));

        assertThat(result).isSameAs(independent);
        verify(propagator).extract(any(), any());
    }

    @Test
    void futureVersionTraceparentCanContinueTheExtractedTrace() {
        Span.Builder extracted = mock(Span.Builder.class);
        Span continued = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(extracted);
        given(extracted.name("rabbitmq.consume")).willReturn(extracted);
        given(extracted.kind(Span.Kind.CONSUMER)).willReturn(extracted);
        given(extracted.start()).willReturn(continued);

        Span result = handler.continueTrace(message(
                "01-0123456789abcdef0123456789abcdef-0123456789abcdef-01-extra"));

        assertThat(result).isSameAs(continued);
        verify(extracted, times(1)).start();
        verify(tracer, never()).spanBuilder();
    }

    @Test
    void independentConsumerSpanDoesNotInheritAmbientSpan() {
        Span ambient = mock(Span.class);
        given(tracer.currentSpan()).willReturn(ambient);
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(null));

        assertThat(result).isSameAs(independent);
        assertThat(result).isNotSameAs(ambient);
        verify(builder).setNoParent();
        verify(tracer, never()).nextSpan(ambient);
        verify(tracer, never()).currentSpan();
    }

    @Test
    void extractorFailureStartsIndependentConsumerSpan() {
        Span.Builder builder = mock(Span.Builder.class);
        Span independent = mock(Span.class);
        given(propagator.extract(any(), any())).willThrow(new IllegalArgumentException("invalid traceparent"));
        given(tracer.spanBuilder()).willReturn(builder);
        given(builder.setNoParent()).willReturn(builder);
        given(builder.name("rabbitmq.consume")).willReturn(builder);
        given(builder.kind(Span.Kind.CONSUMER)).willReturn(builder);
        given(builder.start()).willReturn(independent);

        Span result = handler.continueTrace(message(
                "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));

        assertThat(result).isSameAs(independent);
        verify(tracer, never()).currentSpan();
    }

    @Test
    void validTraceparentContinuesTheExtractedTrace() {
        Span.Builder extracted = mock(Span.Builder.class);
        Span continued = mock(Span.class);
        given(propagator.extract(any(), any())).willReturn(extracted);
        given(extracted.name("rabbitmq.consume")).willReturn(extracted);
        given(extracted.kind(Span.Kind.CONSUMER)).willReturn(extracted);
        given(extracted.start()).willReturn(continued);

        Span result = handler.continueTrace(message(
                "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01"));

        assertThat(result).isSameAs(continued);
        verify(extracted, times(1)).start();
    }

    @Test
    void startAndCleanupEndsAndScopesTheSpan() {
        Span span = mock(Span.class);
        Tracer.SpanInScope scope = mock(Tracer.SpanInScope.class);
        given(tracer.withSpan(span)).willReturn(scope);
        boolean[] ran = {false};

        handler.startAndCleanup(span, () -> ran[0] = true);

        assertThat(ran[0]).isTrue();
        verify(span, never()).start();
        verify(span).end();
        verify(scope).close();
    }

    @Test
    void startAndCleanupClosesScopeAndEndsSpanWhenOperationThrows() {
        Span span = mock(Span.class);
        Tracer.SpanInScope scope = mock(Tracer.SpanInScope.class);
        given(tracer.withSpan(span)).willReturn(scope);

        assertThatThrownBy(() -> handler.startAndCleanup(span, () -> {
            throw new IllegalStateException("listener failed");
        })).isInstanceOf(IllegalStateException.class);

        verify(scope).close();
        verify(span).end();
    }

    @Test
    void nullSpanRunsOperationWithoutCreatingScopeOrSpan() {
        boolean[] ran = {false};

        handler.startAndCleanup(null, () -> ran[0] = true);

        assertThat(ran[0]).isTrue();
        verify(tracer, never()).withSpan(any());
    }

    private static Message message(String traceparent) {
        MessageProperties properties = new MessageProperties();
        if (traceparent != null) {
            properties.setHeader("traceparent", traceparent);
        }
        return new Message("{\"eventId\":\"00000000-0000-0000-0000-000000000001\"}"
                .getBytes(StandardCharsets.UTF_8), properties);
    }
}
