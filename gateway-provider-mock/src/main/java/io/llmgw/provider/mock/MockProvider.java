package io.llmgw.provider.mock;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 内置的确定性 Provider：不联网，同一输入永远得到同一输出，便于断言和演示。
 *
 * <p>通过配置选项注入故障：{@code failMode} 取 none/timeout/malformed/error500，
 * {@code delayMs} 模拟耗时；超过剩余预算时直接抛 TIMEOUT，符合 Provider 自律约定。
 */
public final class MockProvider implements LlmProvider {

    private static final String ID = "mock";

    @Override
    public ProviderInfo info() {
        return new ProviderInfo(ID, "Local deterministic mock", SPI_VERSION,
                Set.of("text.chat", "deterministic"), Map.of());
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        String mode = context.settings().getOrDefault("failMode", "none");
        if (!"none".equals(mode)) {
            throw injectedFailure(mode);
        }
        long delayMs = delayMs(context);
        long budgetMs = context.remainingTimeout().toMillis();
        if (delayMs > budgetMs) {
            throw new GatewayException(ErrorCode.TIMEOUT,
                    "mock delay of " + delayMs + " ms exceeds the " + budgetMs + " ms budget", false, ID);
        }
        sleep(delayMs);

        List<Message> messages = request.messages();
        String last = messages.get(messages.size() - 1).content();
        String text = "[mock] 收到 " + messages.size() + " 条消息，最后一条："
                + last.substring(0, Math.min(40, last.length()));
        String finishReason = "stop";
        if (request.maxTokens() != null) {
            int limit = request.maxTokens() * 4;
            if (text.length() > limit) {
                text = text.substring(0, limit);
                finishReason = "length";
            }
        }
        // Mock 没有分词器，用量报 UNKNOWN，不伪造计费数据。
        return new ChatResponse(text, finishReason, Usage.UNKNOWN, ID, 0, context.requestId());
    }

    private static long delayMs(ProviderContext context) throws GatewayException {
        String raw = context.settings().getOrDefault("delayMs", "0");
        try {
            long value = Long.parseLong(raw);
            return Math.max(0, value);
        } catch (NumberFormatException e) {
            throw new GatewayException(ErrorCode.CONFIG_INVALID,
                    "mock delayMs must be an integer, got '" + raw + "'", false, ID, e);
        }
    }

    private static GatewayException injectedFailure(String mode) {
        return switch (mode) {
            case "timeout" -> new GatewayException(ErrorCode.TIMEOUT,
                    "injected mock timeout", false, ID);
            case "malformed" -> new GatewayException(ErrorCode.INVALID_RESPONSE,
                    "injected mock malformed response", false, ID);
            default -> new GatewayException(ErrorCode.UPSTREAM_ERROR,
                    "injected mock upstream error: " + mode, true, ID);
        };
    }

    private static void sleep(long delayMs) throws GatewayException {
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException(ErrorCode.TIMEOUT, "mock interrupted", false, ID, e);
        }
    }
}
