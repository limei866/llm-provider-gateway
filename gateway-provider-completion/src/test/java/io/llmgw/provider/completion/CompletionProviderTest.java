package io.llmgw.provider.completion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.llmgw.contract.ProviderContract;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletionProviderTest extends ProviderContract {
    private HttpServer server;
    private volatile JsonNode received;
    private volatile String body;
    private volatile int status;
    private volatile int delay;
    private final ChatRequest request = new ChatRequest(List.of(new Message(Message.Role.SYSTEM, "rules"),
            new Message(Message.Role.USER, "hello")), 12, 0.5, 1000, Map.of());

    @BeforeEach void start() throws Exception {
        body = "{\"choices\":[{\"text\":\"mapped result\",\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":5}}";
        status = 200;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/completions", exchange -> {
            try (exchange) {
                received = new ObjectMapper().readTree(exchange.getRequestBody());
                try { Thread.sleep(delay); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); }
    protected LlmProvider provider() { return new CompletionProvider(); }
    protected String expectedText() { return "mapped result"; }
    protected ProviderContext context() {
        return new ProviderContext() {
            public Duration remainingTimeout() { return Duration.ofMillis(delay > 0 ? 50 : 2000); }
            public String requestId() { return "contract-request"; }
            public Map<String, String> settings() {
                return Map.of("endpoint", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/completions");
            }
            public void log(String text) { }
        };
    }
    @Test void mapsBothDirections() throws Exception {
        var response = provider().invoke(request, context());
        assertEquals("SYSTEM: rules\nUSER: hello", received.get("prompt").textValue());
        assertEquals(12, received.get("max_tokens").intValue());
        assertEquals(0.5, received.get("temperature").doubleValue());
        assertEquals("mapped result", response.text());
        assertEquals(7, response.usage().promptTokens());
        assertEquals(5, response.usage().completionTokens());
    }
    @Test void malformedAndInvalidUsage() {
        for (String invalid : List.of("{oops", "{}", "null",
                "{\"choices\":[{\"text\":\"ok\",\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":-1}}")) {
            body = invalid;
            assertEquals(ErrorCode.INVALID_RESPONSE,
                    assertThrows(GatewayException.class, () -> provider().invoke(request, context())).code());
        }
    }
    @Test void upstreamFailureAndTimeout() {
        status = 500;
        var failure = assertThrows(GatewayException.class, () -> provider().invoke(request, context()));
        assertEquals(ErrorCode.UPSTREAM_ERROR, failure.code());
        assertTrue(failure.retriable());
        status = 200;
        delay = 300;
        assertEquals(ErrorCode.TIMEOUT,
                assertThrows(GatewayException.class, () -> provider().invoke(request, context())).code());
    }
}
