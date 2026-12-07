package io.llmgw.provider.mock;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;
import java.util.Map;
import java.util.Set;

public final class MockProvider implements LlmProvider {
    public ProviderInfo info() {
        return new ProviderInfo("mock", "Local deterministic mock", SPI_VERSION,
                Set.of("text.chat", "deterministic"), Map.of());
    }

    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        String mode = context.settings().getOrDefault("failMode", "none");
        if (!"none".equals(mode)) {
            ErrorCode code = switch (mode) {
                case "timeout" -> ErrorCode.TIMEOUT;
                case "malformed" -> ErrorCode.INVALID_RESPONSE;
                default -> ErrorCode.UPSTREAM_ERROR;
            };
            throw new GatewayException(code, "injected mock failure: " + mode, code == ErrorCode.UPSTREAM_ERROR, "mock");
        }
        try {
            Thread.sleep(Long.parseLong(context.settings().getOrDefault("delayMs", "0")));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(ErrorCode.TIMEOUT, "mock interrupted", false, "mock", e);
        }
        String last = request.messages().get(request.messages().size() - 1).content();
        String text = "[mock] 收到 " + request.messages().size() + " 条消息，最后一条："
                + last.substring(0, Math.min(40, last.length()));
        boolean truncated = request.maxTokens() != null && text.length() > request.maxTokens();
        if (truncated) { text = text.substring(0, request.maxTokens()); }
        // Mock has no tokenizer; report unknown token counts rather than fabricated billing data.
        return new ChatResponse(text, truncated ? "length" : "stop", Usage.UNKNOWN, "mock", 0, context.requestId());
    }
}
