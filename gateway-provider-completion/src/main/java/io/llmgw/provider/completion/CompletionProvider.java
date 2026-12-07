package io.llmgw.provider.completion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 第二种协议的独立扩展：把统一 {@code messages} 折叠成单段 prompt，调用本地模拟的
 * {@code POST /v1/completions}，再把上游 JSON 映射回统一响应。
 *
 * <p>本模块只依赖 {@code gateway-spi}，不依赖 core；按插件 JAR 放入 {@code plugins/} 即可生效。
 */
public final class CompletionProvider implements LlmProvider {

    private static final String ID = "completion";

    private static final Logger LOG = LoggerFactory.getLogger(CompletionProvider.class);

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final int CONNECT_TIMEOUT_MS = 3000;

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
            .build();

    @Override
    public ProviderInfo info() {
        return new ProviderInfo(ID, "Completion protocol adapter", SPI_VERSION,
                Set.of("text.chat"), Map.of());
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        String endpoint = context.settings().get("endpoint");
        if (endpoint == null || endpoint.isBlank()) {
            throw failure(ErrorCode.CONFIG_INVALID, "completion endpoint is not configured", false);
        }
        Duration remaining = context.remainingTimeout();
        if (remaining.isZero() || remaining.isNegative()) {
            throw failure(ErrorCode.TIMEOUT, "time budget exhausted before the call", false);
        }
        String body;
        try {
            body = JSON.writeValueAsString(payload(request, context));
        } catch (IOException e) {
            throw failure(ErrorCode.INVALID_REQUEST, "cannot serialise the completion payload", false);
        }
        try {
            HttpRequest http = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(remaining)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                boolean retriable = status == 429 || status >= 500;
                throw failure(ErrorCode.UPSTREAM_ERROR, "upstream returned HTTP " + status, retriable);
            }
            return decode(response.body(), context.requestId());
        } catch (HttpTimeoutException e) {
            throw failure(ErrorCode.TIMEOUT, "upstream did not answer within the time budget", false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(ErrorCode.TIMEOUT, "completion call interrupted", false);
        } catch (IllegalArgumentException e) {
            throw failure(ErrorCode.CONFIG_INVALID, "invalid completion endpoint or timeout", false);
        } catch (IOException e) {
            throw failure(ErrorCode.UPSTREAM_ERROR, "upstream transport failed: " + e.getMessage(), true);
        }
    }

    private Map<String, Object> payload(ChatRequest request, ProviderContext context) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("prompt", buildPrompt(request.messages()));
        payload.put("model", context.settings().getOrDefault("model", "local-completion-1"));
        Integer maxTokens = request.maxTokens();
        if (maxTokens != null) {
            payload.put("max_tokens", maxTokens);
        } else if (context.settings().get("maxTokens") != null) {
            payload.put("max_tokens", Integer.parseInt(context.settings().get("maxTokens")));
        }
        if (request.temperature() != null) {
            payload.put("temperature", request.temperature());
        }
        return payload;
    }

    /** system 前置，user/assistant 保持顺序，末尾补 Assistant:。 */
    static String buildPrompt(List<Message> messages) {
        StringBuilder prompt = new StringBuilder();
        for (Message message : messages) {
            if (message.role() == Message.Role.SYSTEM) {
                appendLine(prompt, "System:", message.content());
            }
        }
        for (Message message : messages) {
            if (message.role() == Message.Role.USER) {
                appendLine(prompt, "User:", message.content());
            } else if (message.role() == Message.Role.ASSISTANT) {
                appendLine(prompt, "Assistant:", message.content());
            }
        }
        prompt.append("Assistant:");
        return prompt.toString();
    }

    private static void appendLine(StringBuilder prompt, String prefix, String content) {
        prompt.append(prefix).append(' ').append(content).append('\n');
    }

    private ChatResponse decode(String body, String requestId) throws GatewayException {
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (IOException e) {
            throw failure(ErrorCode.INVALID_RESPONSE, "upstream body is not valid JSON", false);
        }
        JsonNode choices = root == null ? null : root.get("choices");
        if (choices == null || !choices.isArray() || choices.isEmpty()) {
            throw failure(ErrorCode.INVALID_RESPONSE, "upstream response has no choices", false);
        }
        if (choices.size() > 1) {
            LOG.warn("completion upstream returned {} choices, using the first", choices.size());
        }
        JsonNode choice = choices.get(0);
        JsonNode textNode = choice == null ? null : choice.get("text");
        if (textNode == null || !textNode.isTextual()) {
            throw failure(ErrorCode.INVALID_RESPONSE, "upstream choices[0].text is missing", false);
        }
        JsonNode finishNode = choice.get("finish_reason");
        String finishReason = finishNode != null && finishNode.isTextual()
                ? finishNode.textValue() : "unknown";
        Usage usage = decodeUsage(root.get("usage"));
        return new ChatResponse(textNode.textValue(), finishReason, usage, ID, 0, requestId);
    }

    private static Usage decodeUsage(JsonNode usage) throws GatewayException {
        if (usage == null || usage.isNull()) {
            return Usage.UNKNOWN;
        }
        if (!usage.isObject()) {
            throw failure(ErrorCode.INVALID_RESPONSE, "usage must be an object", false);
        }
        JsonNode prompt = usage.get("prompt_tokens");
        JsonNode completion = usage.get("completion_tokens");
        if (prompt == null || completion == null) {
            return Usage.UNKNOWN;
        }
        if (!prompt.isIntegralNumber() || !completion.isIntegralNumber()) {
            throw failure(ErrorCode.INVALID_RESPONSE, "usage token counts must be integers", false);
        }
        int promptTokens = prompt.intValue();
        int completionTokens = completion.intValue();
        if (promptTokens < 0 || completionTokens < 0) {
            throw failure(ErrorCode.INVALID_RESPONSE, "usage token counts must not be negative", false);
        }
        return new Usage(promptTokens, completionTokens);
    }

    private static GatewayException failure(ErrorCode code, String message, boolean retriable) {
        return new GatewayException(code, message, retriable, ID);
    }
}
