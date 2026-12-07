package io.llmgw.provider.completion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 独立协议适配器：仅依赖公开 SPI 和宿主提供的 Jackson，不引用核心内部类。 */
public final class CompletionProvider implements LlmProvider {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Override
    public ProviderInfo info() {
        return new ProviderInfo("completion", "Completion HTTP adapter", SPI_VERSION,
                Set.of("text.chat"), Map.of());
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        Duration budget = context.remainingTimeout();
        if (budget.isZero() || budget.isNegative()) {
            throw failure(ErrorCode.TIMEOUT, "completion time budget exhausted", false);
        }
        long started = System.nanoTime();
        URI endpoint = endpoint(context.settings().get("endpoint"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", context.settings().getOrDefault("model", "local-completion-1"));
        payload.put("prompt", request.messages().stream()
                .map(message -> message.role().name() + ": " + message.content())
                .collect(Collectors.joining("\n")));
        if (request.maxTokens() != null) {
            payload.put("max_tokens", request.maxTokens());
        }
        if (request.temperature() != null) {
            payload.put("temperature", request.temperature());
        }
        try {
            String body = JSON.writeValueAsString(payload);
            Duration remaining = budget.minusNanos(System.nanoTime() - started);
            if (remaining.isZero() || remaining.isNegative()) {
                throw failure(ErrorCode.TIMEOUT, "completion time budget exhausted", false);
            }
            HttpRequest http = HttpRequest.newBuilder(endpoint).timeout(remaining)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw failure(ErrorCode.UPSTREAM_ERROR, "upstream HTTP " + status, status == 429 || status >= 500);
            }
            return decode(response.body(), context.requestId());
        } catch (HttpTimeoutException e) {
            throw failure(ErrorCode.TIMEOUT, "completion upstream timed out", false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(ErrorCode.TIMEOUT, "completion request interrupted", false);
        } catch (IOException e) {
            throw failure(ErrorCode.UPSTREAM_ERROR, "completion transport failed", true);
        }
    }

    private static URI endpoint(String value) throws GatewayException {
        try {
            URI uri = URI.create(value == null ? "" : value);
            if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme())) || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("HTTP(S) endpoint required");
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw failure(ErrorCode.CONFIG_INVALID, "completion endpoint must be an absolute HTTP(S) URL", false);
        }
    }

    private static ChatResponse decode(String body, String requestId) throws GatewayException {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode choice = root == null ? JSON.missingNode() : root.path("choices").path(0);
            if (!choice.path("text").isTextual() || !choice.path("finish_reason").isTextual()
                    || choice.path("finish_reason").textValue().isBlank()) {
                throw failure(ErrorCode.INVALID_RESPONSE, "missing choices[0].text/finish_reason", false);
            }
            JsonNode usage = root.path("usage");
            if (!usage.isMissingNode() && !usage.isNull() && !usage.isObject()) {
                throw failure(ErrorCode.INVALID_RESPONSE, "usage must be an object", false);
            }
            return new ChatResponse(choice.get("text").textValue(), choice.get("finish_reason").textValue(),
                    new Usage(tokens(usage, "prompt_tokens"), tokens(usage, "completion_tokens")),
                    "completion", 0, requestId);
        } catch (IOException e) {
            throw failure(ErrorCode.INVALID_RESPONSE, "completion upstream returned malformed JSON", false);
        }
    }

    private static int tokens(JsonNode usage, String name) throws GatewayException {
        JsonNode value = usage.path(name);
        if (value.isMissingNode() || value.isNull()) {
            return 0;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw failure(ErrorCode.INVALID_RESPONSE, "invalid usage." + name, false);
        }
        return value.intValue();
    }

    private static GatewayException failure(ErrorCode code, String message, boolean retriable) {
        return new GatewayException(code, message, retriable, "completion");
    }
}
