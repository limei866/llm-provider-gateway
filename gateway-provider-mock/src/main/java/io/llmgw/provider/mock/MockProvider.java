package io.llmgw.provider.mock;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** 内置基础能力：确定性回复、字符截断和可配置故障，不进行模型推理。 */
public final class MockProvider implements LlmProvider {

    @Override
    public ProviderInfo info() {
        return new ProviderInfo("mock", "Local deterministic mock", SPI_VERSION,
                Set.of("text.chat", "deterministic"), Map.of());
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        Duration budget = context.remainingTimeout();
        if (budget.isZero() || budget.isNegative()) {
            throw failure(ErrorCode.TIMEOUT, "mock time budget exhausted", false);
        }
        String mode = context.settings().getOrDefault("failMode", "none");
        switch (mode) {
            case "timeout":
                throw failure(ErrorCode.TIMEOUT, "injected mock timeout", false);
            case "malformed":
                throw failure(ErrorCode.INVALID_RESPONSE, "injected malformed response", false);
            case "error500":
                throw failure(ErrorCode.UPSTREAM_ERROR, "injected upstream HTTP 500", true);
            case "none":
                break;
            default:
                throw failure(ErrorCode.CONFIG_INVALID, "unknown mock failMode: " + mode, false);
        }
        long delay;
        try {
            delay = Long.parseLong(context.settings().getOrDefault("delayMs", "0"));
            if (delay < 0) {
                throw new NumberFormatException("negative delay");
            }
        } catch (NumberFormatException e) {
            throw failure(ErrorCode.CONFIG_INVALID, "mock delayMs must be a nonnegative integer", false);
        }
        long available = Math.max(1, budget.toMillis());
        try {
            Thread.sleep(Math.min(delay, available));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(ErrorCode.TIMEOUT, "mock interrupted", false);
        }
        if (delay >= available) {
            throw failure(ErrorCode.TIMEOUT, "mock delay exceeds time budget", false);
        }
        String last = request.messages().get(request.messages().size() - 1).content();
        String text = "[mock] 收到 " + request.messages().size() + " 条消息，最后一条：" + truncate(last, 40);
        boolean limited = request.maxTokens() != null
                && text.codePointCount(0, text.length()) > request.maxTokens();
        if (limited) {
            text = truncate(text, request.maxTokens());
        }
        // 没有真实分词器，遵循 Usage 契约，以 0 表示未知。
        return new ChatResponse(text, limited ? "length" : "stop", Usage.UNKNOWN,
                "mock", 0, context.requestId());
    }

    private static String truncate(String value, int count) {
        int length = Math.min(count, value.codePointCount(0, value.length()));
        return value.substring(0, value.offsetByCodePoints(0, length));
    }

    private static GatewayException failure(ErrorCode code, String message, boolean retriable) {
        return new GatewayException(code, message, retriable, "mock");
    }
}
