package io.llmgw.contract;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 两种 Provider 共用的公开契约测试；不依赖核心实现。 */
public abstract class ProviderContract {

    protected abstract LlmProvider provider();

    protected abstract Map<String, String> normalSettings();

    protected abstract Map<String, String> failingSettings();

    protected abstract String expectedText();

    protected ChatRequest request() {
        return new ChatRequest(List.of(new Message(Message.Role.USER, "hello")), null, null, null, Map.of());
    }

    protected ProviderContext context(Map<String, String> settings, Duration budget) {
        Map<String, String> snapshot = Map.copyOf(settings);
        return new ProviderContext() {
            @Override
            public Duration remainingTimeout() {
                return budget;
            }

            @Override
            public String requestId() {
                return "contract-request";
            }

            @Override
            public Map<String, String> settings() {
                return snapshot;
            }

            @Override
            public void log(String message) {
                // 契约测试不依赖具体日志实现。
            }
        };
    }

    @Test
    public void metadataMatchesPublicContract() {
        assertEquals(LlmProvider.SPI_VERSION, provider().info().spiVersion());
        assertTrue(provider().info().id().matches("[a-z][a-z0-9-]*"));
        assertTrue(provider().info().capabilities().contains("text.chat"));
    }

    @Test
    public void successfulCallUsesUnifiedResponse() throws Exception {
        ChatResponse result = provider().invoke(request(), context(normalSettings(), Duration.ofSeconds(3)));
        assertEquals(expectedText(), result.text());
        assertEquals("stop", result.finishReason());
        assertEquals(provider().info().id(), result.providerId());
        assertEquals("contract-request", result.requestId());
        assertTrue(result.usage().promptTokens() >= 0);
        assertTrue(result.usage().completionTokens() >= 0);
    }

    @Test
    public void upstreamFailureUsesUnifiedError() {
        GatewayException error = assertThrows(GatewayException.class,
                () -> provider().invoke(request(), context(failingSettings(), Duration.ofSeconds(3))));
        assertEquals(ErrorCode.UPSTREAM_ERROR, error.code());
        assertEquals(provider().info().id(), error.providerId());
        assertTrue(error.retriable());
    }

    @Test
    public void exhaustedBudgetIsRejected() {
        GatewayException error = assertThrows(GatewayException.class,
                () -> provider().invoke(request(), context(normalSettings(), Duration.ZERO)));
        assertEquals(ErrorCode.TIMEOUT, error.code());
        assertFalse(error.retriable());
    }
}
