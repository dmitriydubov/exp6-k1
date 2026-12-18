package com.example.billing.adapter.gateway;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Payment gateway double on {@link HttpServer}: answers per route ("POST /v1/charges") from a queue, then from the
 * route default; records every request before answering and can hold a request until the test releases it.
 */
public final class GatewayStub implements AutoCloseable {

    public static final String CHARGES = "POST /v1/charges";
    public static final String REFUNDS = "POST /v1/refunds";
    public static final String CHARGE_STATUS = "GET /v1/charges";
    public static final String REFUND_STATUS = "GET /v1/refunds";

    public record Request(String route, String query, String contentType, String idempotencyKey, String body) {
    }

    public record Answer(int status, String body, Duration delay) {

        public static Answer of(int status, String body) {
            return new Answer(status, body, Duration.ZERO);
        }

        public static Answer status(int status) {
            return of(status, "");
        }

        public Answer after(Duration wait) {
            return new Answer(status, body, wait);
        }
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Deque<Answer>> queued = new ConcurrentHashMap<>();
    private final Map<String, Answer> defaults = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> holds = new ConcurrentHashMap<>();

    private GatewayStub(HttpServer server) {
        this.server = server;
        reset();
    }

    public static GatewayStub start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task, "gateway-stub");
                thread.setDaemon(true);
                return thread;
            }));
            GatewayStub stub = new GatewayStub(server);
            server.createContext("/", stub::handle);
            server.start();
            return stub;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static String chargeBody(String chargeId, String status, String declineCode) {
        String code = declineCode == null ? "null" : "\"" + declineCode + "\"";
        return "{\"chargeId\":\"" + chargeId + "\",\"status\":\"" + status + "\",\"declineCode\":" + code + "}";
    }

    public static String refundBody(String refundId, String status) {
        return "{\"refundId\":\"" + refundId + "\",\"status\":\"" + status + "\"}";
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        requests.clear();
        queued.clear();
        holds.values().forEach(CountDownLatch::countDown);
        holds.clear();
        defaults.put(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)));
        defaults.put(REFUNDS, Answer.of(201, refundBody("re_1", "SUCCEEDED")));
        defaults.put(CHARGE_STATUS, Answer.status(503));
        defaults.put(REFUND_STATUS, Answer.status(503));
    }

    public void enqueue(String route, Answer... answers) {
        queued.computeIfAbsent(route, key -> new ArrayDeque<>()).addAll(List.of(answers));
    }

    public void answerAlways(String route, Answer answer) {
        defaults.put(route, answer);
    }

    public CountDownLatch holdNext(String route) {
        CountDownLatch latch = new CountDownLatch(1);
        holds.put(route, latch);
        return latch;
    }

    public List<Request> requests(String route) {
        return requests.stream().filter(request -> request.route().equals(route)).toList();
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Request(route, exchange.getRequestURI().getRawQuery(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"), body));
        Answer answer = nextAnswer(route);
        await(Optional.ofNullable(holds.remove(route)));
        pause(answer.delay());
        respond(exchange, answer);
    }

    private synchronized Answer nextAnswer(String route) {
        Deque<Answer> queue = queued.get(route);
        Answer next = queue == null ? null : queue.pollFirst();
        return next == null ? defaults.getOrDefault(route, Answer.status(404)) : next;
    }

    private static void await(Optional<CountDownLatch> hold) {
        hold.ifPresent(latch -> {
            try {
                latch.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private static void pause(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, Answer answer) {
        byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
        try (exchange; OutputStream out = exchange.getResponseBody()) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
            out.write(bytes);
        } catch (IOException ex) {
            // the client gave up waiting: the read timeout under test
        }
    }
}
