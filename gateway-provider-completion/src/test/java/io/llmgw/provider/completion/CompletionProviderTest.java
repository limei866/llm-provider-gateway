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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletionProviderTest extends ProviderContract {

    private HttpServer server;

    private volatile JsonNode received;

    private volatile String body;

    private volatile int status;

    private volatile long delayMs;

    private final ChatRequest request = new ChatRequest(
            List.of(new Message(Message.Role.SYSTEM, "rules"),
                    new Message(Message.Role.USER, "hello")),
            12, 0.5, 1000, Map.of());

    @BeforeEach
    void start() throws Exception {
        body = "{\"choices\":[{\"text\":\"mapped result\",\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":5}}";
        status = 200;
        delayMs = 0;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/completions", exchange -> {
            try (exchange) {
                received = new ObjectMapper().readTree(exchange.getRequestBody());
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Override
    protected LlmProvider provider() {
        return new CompletionProvider();
    }

    @Override
    protected ChatRequest sampleRequest() {
        return request;
    }

    @Override
    protected ProviderContext context() {
        return context(2000, serverEndpoint());
    }

    @Override
    protected ProviderContext failureContext() {
        return context(2000, "http://127.0.0.1:1/v1/completions");
    }

    @Override
    protected ProviderContext slowContext() {
        delayMs = 300;
        return context(50, serverEndpoint());
    }

    @Test
    void mapsUnifiedMessagesToCompletionPayload() throws Exception {
        var response = new CompletionProvider().invoke(request, context());

        assertEquals("System: rules\nUser: hello\nAssistant:", received.get("prompt").textValue());
        assertEquals(12, received.get("max_tokens").intValue());
        assertEquals(0.5, received.get("temperature").doubleValue());
        assertEquals("mapped result", response.text());
        assertEquals("stop", response.finishReason());
        assertEquals(7, response.usage().promptTokens());
        assertEquals(5, response.usage().completionTokens());
    }

    @Test
    void multipleChoicesUseTheFirstOne() throws Exception {
        body = "{\"choices\":[{\"text\":\"first\",\"finish_reason\":\"stop\"},"
                + "{\"text\":\"second\",\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}";

        var response = new CompletionProvider().invoke(request, context());

        assertEquals("first", response.text());
    }

    @Test
    void missingFinishReasonBecomesUnknown() throws Exception {
        body = "{\"choices\":[{\"text\":\"text only\"}],\"usage\":{\"prompt_tokens\":1,"
                + "\"completion_tokens\":1}}";

        var response = new CompletionProvider().invoke(request, context());

        assertEquals("unknown", response.finishReason());
    }

    @Test
    void malformedBodiesAreInvalidResponses() {
        for (String invalid : List.of("{oops", "{}", "null",
                "{\"choices\":[]}",
                "{\"choices\":[{}]}",
                "{\"choices\":[{\"text\":\"ok\",\"finish_reason\":\"stop\"}],\"usage\":[]}")) {
            body = invalid;

            GatewayException error = assertThrows(GatewayException.class,
                    () -> new CompletionProvider().invoke(request, context()));

            assertEquals(ErrorCode.INVALID_RESPONSE, error.code(), "body: " + invalid);
        }
    }

    @Test
    void non2xxIsUpstreamErrorWithRetriableFlag() {
        status = 500;
        GatewayException error = assertThrows(GatewayException.class,
                () -> new CompletionProvider().invoke(request, context()));
        assertEquals(ErrorCode.UPSTREAM_ERROR, error.code());
        assertTrue(error.retriable());

        status = 429;
        GatewayException limited = assertThrows(GatewayException.class,
                () -> new CompletionProvider().invoke(request, context()));
        assertTrue(limited.retriable());

        status = 400;
        GatewayException rejected = assertThrows(GatewayException.class,
                () -> new CompletionProvider().invoke(request, context()));
        assertEquals(ErrorCode.UPSTREAM_ERROR, rejected.code());
        assertTrue(!rejected.retriable());
    }

    @Test
    void missingEndpointIsConfigError() {
        ProviderContext noEndpoint = context(2000, null);

        GatewayException error = assertThrows(GatewayException.class,
                () -> new CompletionProvider().invoke(request, noEndpoint));

        assertEquals(ErrorCode.CONFIG_INVALID, error.code());
    }

    private String serverEndpoint() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/completions";
    }

    private static ProviderContext context(long budgetMs, String endpoint) {
        return new ProviderContext() {
            @Override
            public Duration remainingTimeout() {
                return Duration.ofMillis(budgetMs);
            }

            @Override
            public String requestId() {
                return "completion-contract-request";
            }

            @Override
            public Map<String, String> settings() {
                return endpoint == null ? Map.of() : Map.of("endpoint", endpoint);
            }

            @Override
            public void log(String message) {
            }
        };
    }
}
