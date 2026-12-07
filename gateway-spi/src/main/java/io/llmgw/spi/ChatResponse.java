package io.llmgw.spi;

/**
 * 所有 provider 统一返回的响应对象。
 *
 * <p>“未抛出异常”即视为成功，因此 {@code text} 可能为空（例如生成被 maxTokens 截断时）。
 * {@code finishReason} 始终有值。
 */
public record ChatResponse(
        String text,
        String finishReason,
        Usage usage,
        String providerId,
        long latencyMs,
        String requestId) {
}
