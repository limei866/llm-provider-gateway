package io.llmgw.provider.completion;

import com.sun.net.httpserver.HttpServer;
import io.llmgw.contract.ProviderContract;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.upstream.MockUpstreamServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CompletionProviderTest extends ProviderContract {

    private MockUpstreamServer normal;
    private MockUpstreamServer failing;
    private HttpServer raw;

    @BeforeEach
    void start() throws Exception {
        normal = new MockUpstreamServer(0, MockUpstreamServer.Mode.NORMAL, 0);
        failing = new MockUpstreamServer(0, MockUpstreamServer.Mode.ERROR500, 0);
        normal.start();
        failing.start();
    }

    @AfterEach
    void stop() {
        normal.close();
        failing.close();
        if (raw != null) {
            raw.stop(0);
        }
    }

    @Override
    protected LlmProvider provider() {
        return new CompletionProvider();
    }

    private Map<String, String> settings(int port) {
        return Map.of("endpoint", "http://127.0.0.1:" + port + "/v1/completions", "model", "fixture-model");
    }

    @Override
    protected Map<String, String> normalSettings() {
        return settings(normal.port());
    }

    @Override
    protected Map<String, String> failingSettings() {
        return settings(failing.port());
    }

    @Override
    protected String expectedText() {
        return "[completion] USER: hello";
    }

    @Test
    void mapsMessagesAndParametersAcrossRealHttp() throws Exception {
        ChatRequest request = new ChatRequest(List.of(new Message(Message.Role.SYSTEM, "rules"),
                new Message(Message.Role.USER, "你好")), 1000, 0.5, null, null);
        var result = provider().invoke(request, context(normalSettings(), Duration.ofSeconds(3)));
        var received = normal.lastRequest();
        assertEquals("SYSTEM: rules\nUSER: 你好", received.get("prompt").textValue());
        assertEquals("fixture-model", received.get("model").textValue());
        assertEquals(1000, received.get("max_tokens").intValue());
        assertEquals(0.5, received.get("temperature").doubleValue());
        assertEquals("[completion] SYSTEM: rules\nUSER: 你好", result.text());
        assertEquals(7, result.usage().promptTokens());
        assertEquals(5, result.usage().completionTokens());
    }

    @Test
    void omittedParametersUseUpstreamDefaultsAndLengthIsPreserved() throws Exception {
        provider().invoke(request(), context(normalSettings(), Duration.ofSeconds(3)));
        assertFalse(normal.lastRequest().has("max_tokens"));
        assertFalse(normal.lastRequest().has("temperature"));
        ChatRequest limited = new ChatRequest(request().messages(), 3, null, null, null);
        var result = provider().invoke(limited, context(normalSettings(), Duration.ofSeconds(3)));
        assertEquals("[co", result.text());
        assertEquals("length", result.finishReason());
    }

    private Map<String, String> response(int status, String body) throws Exception {
        if (raw != null) {
            raw.stop(0);
        }
        raw = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        raw.createContext("/v1/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        raw.start();
        return settings(raw.getAddress().getPort());
    }

    @Test
    void invalidJsonFieldsAndUsageAreRejected() throws Exception {
        String choice = "\"choices\":[{\"text\":\"ok\",\"finish_reason\":\"stop\"}]";
        for (String body : List.of("{bad", "null", "{}", "{\"choices\":[]}",
                "{" + choice + ",\"usage\":{\"prompt_tokens\":-1}}",
                "{" + choice + ",\"usage\":{\"completion_tokens\":\"5\"}}",
                "{" + choice + ",\"usage\":{\"prompt_tokens\":2147483648}}",
                "{" + choice + ",\"usage\":[]}")) {
            var settings = response(200, body);
            assertEquals(ErrorCode.INVALID_RESPONSE, assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(settings, Duration.ofSeconds(3)))).code());
        }
    }

    @Test
    void absentUsageIsUnknownAndEmptyTextIsAllowed() throws Exception {
        var settings = response(200, "{\"choices\":[{\"text\":\"\",\"finish_reason\":\"stop\"}]}");
        var result = provider().invoke(request(), context(settings, Duration.ofSeconds(3)));
        assertEquals("", result.text());
        assertEquals(0, result.usage().promptTokens());
        assertEquals(0, result.usage().completionTokens());
    }

    @Test
    void httpRetryabilityMatchesProtocol() throws Exception {
        for (int status : List.of(400, 401, 429, 500)) {
            var settings = response(status, "{}");
            var error = assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(settings, Duration.ofSeconds(3))));
            assertEquals(ErrorCode.UPSTREAM_ERROR, error.code());
            assertEquals(status == 429 || status >= 500, error.retriable());
        }
    }

    @Test
    void slowUpstreamUsesTimeoutAndMalformedModeUsesInvalidResponse() throws Exception {
        try (var slow = new MockUpstreamServer(0, MockUpstreamServer.Mode.SLOW, 300);
                var malformed = new MockUpstreamServer(0, MockUpstreamServer.Mode.MALFORMED, 0)) {
            slow.start();
            malformed.start();
            assertEquals(ErrorCode.TIMEOUT, assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(settings(slow.port()), Duration.ofMillis(40)))).code());
            assertEquals(ErrorCode.INVALID_RESPONSE, assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(settings(malformed.port()),
                            Duration.ofSeconds(3)))).code());
        }
    }

    @Test
    void invalidEndpointIsAConfigurationError() {
        for (String endpoint : List.of("", "relative/path", "file:///tmp/test", "http://user:pass@localhost")) {
            assertEquals(ErrorCode.CONFIG_INVALID, assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(Map.of("endpoint", endpoint),
                            Duration.ofSeconds(3)))).code());
        }
    }
}
