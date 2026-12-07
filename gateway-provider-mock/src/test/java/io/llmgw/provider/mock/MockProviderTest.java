package io.llmgw.provider.mock;

import io.llmgw.contract.ProviderContract;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockProviderTest extends ProviderContract {

    private final MockProvider provider = new MockProvider();

    @Override
    protected LlmProvider provider() {
        return provider;
    }

    @Override
    protected ChatRequest sampleRequest() {
        return new ChatRequest(List.of(new Message(Message.Role.USER, "hello")),
                null, null, null, Map.of());
    }

    @Override
    protected ProviderContext context() {
        return context(2000, Map.of("delayMs", "0", "failMode", "none"));
    }

    @Override
    protected ProviderContext failureContext() {
        return context(2000, Map.of("failMode", "error500"));
    }

    @Override
    protected ProviderContext slowContext() {
        return context(50, Map.of("delayMs", "5000", "failMode", "none"));
    }

    @Test
    void sameInputProducesTheSameOutput() throws Exception {
        ChatRequest request = sampleRequest();

        String first = provider.invoke(request, context()).text();
        String second = provider.invoke(request, context()).text();

        assertEquals(first, second);
        assertEquals("[mock] 收到 1 条消息，最后一条：hello", first);
    }

    @Test
    void maxTokensTruncatesAndReportsLength() throws Exception {
        ChatRequest request = new ChatRequest(List.of(new Message(Message.Role.USER, "hello")),
                2, null, null, Map.of());

        var response = provider.invoke(request, context());

        assertEquals(8, response.text().length());
        assertEquals("length", response.finishReason());
    }

    @Test
    void malformedModeIsAnInvalidResponse() {
        ProviderContext broken = context(2000, Map.of("failMode", "malformed"));

        GatewayException error = assertThrows(GatewayException.class,
                () -> provider.invoke(sampleRequest(), broken));

        assertEquals(ErrorCode.INVALID_RESPONSE, error.code());
    }

    @Test
    void error500ModeIsRetriableUpstreamError() {
        ProviderInfo info = provider.info();
        ProviderContext broken = context(2000, Map.of("failMode", "error500"));

        GatewayException error = assertThrows(GatewayException.class,
                () -> provider.invoke(sampleRequest(), broken));

        assertEquals(ErrorCode.UPSTREAM_ERROR, error.code());
        assertTrue(error.retriable());
        assertEquals(info.id(), error.providerId());
    }

    private static ProviderContext context(long budgetMs, Map<String, String> settings) {
        return new ProviderContext() {
            @Override
            public Duration remainingTimeout() {
                return Duration.ofMillis(budgetMs);
            }

            @Override
            public String requestId() {
                return "mock-contract-request";
            }

            @Override
            public Map<String, String> settings() {
                return settings;
            }

            @Override
            public void log(String message) {
            }
        };
    }
}
