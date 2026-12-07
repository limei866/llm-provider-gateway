package io.llmgw.spi;

import java.util.List;
import java.util.Map;

/**
 * 所有 provider 统一收到的请求对象。
 *
 * <p>可空字段表示“使用 provider 的默认值”：{@code maxTokens}、{@code temperature}、
 * {@code timeoutMs}、{@code metadata}。参数校验由 core 负责；除 {@code messages} 外，
 * provider 不应假定任何字段非空。
 */
public record ChatRequest(
        List<Message> messages,
        Integer maxTokens,
        Double temperature,
        Integer timeoutMs,
        Map<String, String> metadata) {
}
