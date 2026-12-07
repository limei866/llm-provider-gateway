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

public final class CompletionProvider implements LlmProvider {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public ProviderInfo info() {
        return new ProviderInfo("completion", "Completion protocol adapter", SPI_VERSION, Set.of("text.chat"), Map.of());
    }

    public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
        String endpoint = context.settings().get("endpoint");
        if (endpoint == null) { throw failure(ErrorCode.CONFIG_INVALID, "completion endpoint missing", false); }
        if (context.remainingTimeout().isZero()) { throw failure(ErrorCode.TIMEOUT, "budget exceeded", false); }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("prompt", request.messages().stream()
                .map(m -> m.role().name() + ": " + m.content()).collect(Collectors.joining("\n")));
        payload.put("model", context.settings().getOrDefault("model", "local-completion-1"));
        if (request.maxTokens() != null) { payload.put("max_tokens", request.maxTokens()); }
        if (request.temperature() != null) { payload.put("temperature", request.temperature()); }
        try {
            HttpRequest http = HttpRequest.newBuilder(URI.create(endpoint)).timeout(context.remainingTimeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload))).build();
            HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw failure(ErrorCode.UPSTREAM_ERROR, "upstream HTTP " + status, status == 429 || status >= 500);
            }
            return decode(response.body(), context.requestId());
        } catch (HttpTimeoutException e) {
            throw failure(ErrorCode.TIMEOUT, "upstream timed out", false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(ErrorCode.TIMEOUT, "upstream interrupted", false);
        } catch (IllegalArgumentException e) {
            throw failure(ErrorCode.CONFIG_INVALID, "invalid completion endpoint or timeout", false);
        } catch (IOException e) {
            throw failure(ErrorCode.UPSTREAM_ERROR, "upstream transport failed", true);
        }
    }

    private ChatResponse decode(String body, String requestId) throws GatewayException {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode choice = root.path("choices").path(0);
            if (!choice.path("text").isTextual() || !choice.path("finish_reason").isTextual()) {
                throw failure(ErrorCode.INVALID_RESPONSE, "missing choices[0].text/finish_reason", false);
            }
            JsonNode usage = root.path("usage");
            return new ChatResponse(choice.get("text").textValue(), choice.get("finish_reason").textValue(),
                    new Usage(tokens(usage, "prompt_tokens"), tokens(usage, "completion_tokens")),
                    "completion", 0, requestId);
        } catch (IOException | RuntimeException e) {
            throw failure(ErrorCode.INVALID_RESPONSE, "malformed upstream response", false);
        }
    }

    private int tokens(JsonNode usage, String field) throws GatewayException {
        JsonNode value = usage.get(field);
        if (value == null) { return 0; }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw failure(ErrorCode.INVALID_RESPONSE, "invalid usage." + field, false);
        }
        return value.intValue();
    }

    private GatewayException failure(ErrorCode code, String message, boolean retry) {
        return new GatewayException(code, message, retry, "completion");
    }
}
