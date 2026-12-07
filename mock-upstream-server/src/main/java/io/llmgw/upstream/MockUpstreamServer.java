package io.llmgw.upstream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 可独立运行的本地协议样例；只监听回环地址，不进行真实模型推理。 */
public final class MockUpstreamServer implements AutoCloseable {

    public enum Mode { NORMAL, SLOW, MALFORMED, ERROR500 }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final ExecutorService executor;
    private final Mode mode;
    private final long delayMs;
    private volatile JsonNode lastRequest;

    public MockUpstreamServer(int port, Mode mode, long delayMs) throws IOException {
        if (port < 0 || port > 65535 || mode == null || delayMs < 0) {
            throw new IllegalArgumentException("port 0..65535, mode and nonnegative delayMs required");
        }
        this.mode = mode;
        this.delayMs = delayMs;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        executor = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "mock-upstream");
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(executor);
        server.createContext("/v1/completions", this::handle);
    }

    public void start() {
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** 测试可检查服务实际收到的协议字段，不共享可变节点。 */
    public JsonNode lastRequest() {
        JsonNode snapshot = lastRequest;
        return snapshot == null ? null : snapshot.deepCopy();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"/v1/completions".equals(exchange.getRequestURI().getPath())) {
                send(exchange, 404, "{\"error\":\"not found\"}");
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "{\"error\":\"POST required\"}");
                return;
            }
            byte[] bytes = exchange.getRequestBody().readNBytes(8 * 1024 * 1024 + 1);
            if (bytes.length > 8 * 1024 * 1024) {
                send(exchange, 413, "{\"error\":\"request too large\"}");
                return;
            }
            JsonNode request;
            try {
                request = JSON.readTree(bytes);
            } catch (IOException e) {
                send(exchange, 400, "{\"error\":\"invalid JSON\"}");
                return;
            }
            if (!valid(request)) {
                send(exchange, 400, "{\"error\":\"invalid prompt/model/max_tokens/temperature\"}");
                return;
            }
            lastRequest = request;
            if (mode == Mode.SLOW) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            if (mode == Mode.ERROR500) {
                send(exchange, 500, "{\"error\":\"simulated upstream failure\"}");
            } else if (mode == Mode.MALFORMED) {
                send(exchange, 200, "{broken JSON");
            } else {
                String text = "[completion] " + request.get("prompt").textValue();
                int max = request.path("max_tokens").asInt(Integer.MAX_VALUE);
                int count = text.codePointCount(0, text.length());
                boolean limited = count > max;
                if (limited) {
                    text = text.substring(0, text.offsetByCodePoints(0, max));
                }
                send(exchange, 200, JSON.writeValueAsString(Map.of(
                        "choices", List.of(Map.of("text", text, "finish_reason", limited ? "length" : "stop")),
                        "usage", Map.of("prompt_tokens", 7, "completion_tokens", 5))));
            }
        }
    }

    private static boolean valid(JsonNode request) {
        if (request == null || !request.isObject() || !request.path("prompt").isTextual()
                || request.path("prompt").textValue().isBlank() || !request.path("model").isTextual()
                || request.path("model").textValue().isBlank()) {
            return false;
        }
        JsonNode max = request.get("max_tokens");
        if (max != null && (!max.isIntegralNumber() || !max.canConvertToInt() || max.intValue() <= 0)) {
            return false;
        }
        JsonNode temperature = request.get("temperature");
        return temperature == null || temperature.isNumber()
                && Double.isFinite(temperature.doubleValue())
                && temperature.doubleValue() >= 0 && temperature.doubleValue() <= 2;
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
