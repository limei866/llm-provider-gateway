package io.llmgw.core.service;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GatewayServiceTest {
    private final ChatRequest valid = new ChatRequest(List.of(new Message(Message.Role.USER, "hi")), null, null, null, null);
    private final AtomicInteger calls = new AtomicInteger();
    private GatewayConfig config(boolean enabled, int timeout, int retries) {
        return new GatewayConfig(1, Path.of("plugins"), "test", timeout, retries,
                Map.of("test", new GatewayConfig.ProviderSettings(enabled, Map.of("apiKey", "dummy"))));
    }
    private LlmProvider provider(String mode) {
        return new LlmProvider() {
            public ProviderInfo info() {
                return new ProviderInfo("test", "Test", "1", Set.of("text.chat"), Map.of());
            }
            public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
                calls.incrementAndGet();
                switch (mode) {
                    case "null": return null;
                    case "crash": throw new IllegalStateException("oops");
                    case "retry":
                        if (calls.get() == 1) { throw new GatewayException(ErrorCode.UPSTREAM_ERROR, "retry", true, "test"); }
                        break;
                    case "slow":
                        try { Thread.sleep(2000); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                        break;
                    default: break;
                }
                return new ChatResponse("hello", "stop", Usage.UNKNOWN, "untrusted", 0, "untrusted");
            }
        };
    }
    @Test void normalAndRedaction() throws Exception {
        try (var gateway = new GatewayService(config(true, 1000, 0), List.of(provider("ok")))) {
            var response = gateway.chat(null, valid);
            assertEquals("hello", response.text());
            assertEquals("test", response.providerId());
            assertEquals(36, response.requestId().length());
            assertEquals("***", gateway.providers().get(0).config().get("apiKey"));
        }
    }
    @Test void boundariesAndMissing() throws Exception {
        try (var gateway = new GatewayService(config(true, 1000, 0), List.of(provider("ok")))) {
            assertEquals(ErrorCode.INVALID_REQUEST, assertThrows(GatewayException.class,
                    () -> gateway.chat(null, new ChatRequest(List.of(), null, null, null, null))).code());
            assertEquals(ErrorCode.INVALID_REQUEST, assertThrows(GatewayException.class,
                    () -> gateway.chat(null, new ChatRequest(valid.messages(), 0, null, null, null))).code());
            assertEquals(ErrorCode.PROVIDER_NOT_FOUND, assertThrows(GatewayException.class,
                    () -> gateway.chat("missing", valid)).code());
        }
    }
    @Test void disabled() throws Exception {
        try (var gateway = new GatewayService(config(false, 1000, 0), List.of(provider("ok")))) {
            assertEquals(List.of(), gateway.providers());
            assertEquals(ErrorCode.PROVIDER_DISABLED, assertThrows(GatewayException.class,
                    () -> gateway.chat(null, valid)).code());
        }
    }
    @Test void failureNormalization() throws Exception {
        for (String mode : List.of("null", "crash")) {
            try (var gateway = new GatewayService(config(true, 1000, 0), List.of(provider(mode)))) {
                assertEquals("null".equals(mode) ? ErrorCode.INVALID_RESPONSE : ErrorCode.INTERNAL,
                        assertThrows(GatewayException.class, () -> gateway.chat(null, valid)).code());
            }
        }
    }
    @Test void timeoutAndRetry() throws Exception {
        try (var gateway = new GatewayService(config(true, 50, 0), List.of(provider("slow")))) {
            long start = System.nanoTime();
            assertEquals(ErrorCode.TIMEOUT, assertThrows(GatewayException.class, () -> gateway.chat(null, valid)).code());
            assertTrue(System.nanoTime() - start < 1_500_000_000L);
        }
        calls.set(0);
        try (var gateway = new GatewayService(config(true, 1000, 1), List.of(provider("retry")))) {
            assertEquals("hello", gateway.chat(null, valid).text());
            assertEquals(2, calls.get());
        }
    }
    @Test void missingDefaultAndDuplicate() {
        assertEquals(ErrorCode.CONFIG_INVALID, assertThrows(GatewayException.class,
                () -> new GatewayService(config(true, 1000, 0), List.of())).code());
        assertEquals(ErrorCode.CONFIG_INVALID, assertThrows(GatewayException.class,
                () -> new GatewayService(config(true, 1000, 0), List.of(provider("ok"), provider("ok")))).code());
    }
}
