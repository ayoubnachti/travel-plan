package com.travelplan.payment.paypal;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A fake PayPal over real HTTP on localhost, so the real HTTP client and its
 * timeouts run. Each call can be told to answer late. The answers are the
 * smallest PayPal bodies PayPalClient reads.
 */
public final class SlowPayPal implements AutoCloseable {

    public static final String CAPTURE_ID = "3C679366HH908993F";

    /** The calls PayPalClient makes, by what ends their path. */
    public enum Call {
        TOKEN, CREATE_ORDER, READ_ORDER, CAPTURE, REFUND
    }

    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final Map<Call, Duration> delays = new ConcurrentHashMap<>();

    public SlowPayPal() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", this::answer);
        server.start();
    }

    public String baseUrl() {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    /** This call answers only after {@code delay}. */
    public void delay(Call call, Duration delay) {
        delays.put(call, delay);
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            Call call = callOf(exchange.getRequestMethod(), exchange.getRequestURI().getPath());
            Thread.sleep(delays.getOrDefault(call, Duration.ZERO).toMillis());
            byte[] body = bodyOf(call).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(call == Call.CREATE_ORDER ? 201 : 200, body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // The client gave up first and closed the connection: nobody reads the answer.
        }
    }

    private static Call callOf(String method, String path) {
        if (path.endsWith("/oauth2/token")) {
            return Call.TOKEN;
        }
        if (path.endsWith("/capture")) {
            return Call.CAPTURE;
        }
        if (path.endsWith("/refund")) {
            return Call.REFUND;
        }
        return "GET".equals(method) ? Call.READ_ORDER : Call.CREATE_ORDER;
    }

    private static String bodyOf(Call call) {
        return switch (call) {
            case TOKEN -> """
                    {"access_token":"A21-slow-token","token_type":"Bearer","expires_in":3600}""";
            case CREATE_ORDER -> """
                    {"id":"ORDER-1","status":"PAYER_ACTION_REQUIRED"}""";
            case READ_ORDER, CAPTURE -> """
                    {"id":"ORDER-1","status":"COMPLETED","payment_source":{"card":{}},
                     "purchase_units":[{"payments":{"captures":[{"id":"%s","status":"COMPLETED"}]}}]}"""
                    .formatted(CAPTURE_ID);
            case REFUND -> """
                    {"id":"1JU08902781691411","status":"COMPLETED"}""";
        };
    }
}
