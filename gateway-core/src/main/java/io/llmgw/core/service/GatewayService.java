package io.llmgw.core.service;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.LoggerFactory;

/** Provider-neutral registry and request scheduler. */
public final class GatewayService implements AutoCloseable {
    private final GatewayConfig config;
    private final Map<String, LlmProvider> providers = new LinkedHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(4, task -> {
        Thread thread = new Thread(task, "gateway-provider");
        thread.setDaemon(true);
        return thread;
    });

    public GatewayService(GatewayConfig config, List<LlmProvider> discovered) throws GatewayException {
        this.config = config;
        for (LlmProvider provider : discovered) {
            ProviderInfo info = provider.info();
            if (!LlmProvider.SPI_VERSION.equals(info.spiVersion())) {
                LoggerFactory.getLogger(GatewayService.class).warn("Skipping incompatible provider {}", info.id());
                continue;
            }
            if (providers.putIfAbsent(info.id(), provider) != null) {
                throw error(ErrorCode.CONFIG_INVALID, "duplicate provider id: " + info.id(), info.id());
            }
        }
        if (!providers.containsKey(config.defaultProvider())) {
            throw error(ErrorCode.CONFIG_INVALID, "default provider not discovered", config.defaultProvider());
        }
    }

    private GatewayConfig.ProviderSettings settings(String id) {
        return config.providers().getOrDefault(id, GatewayConfig.ProviderSettings.DEFAULT);
    }

    public List<ProviderInfo> providers() {
        List<ProviderInfo> result = new ArrayList<>();
        providers.forEach((id, provider) -> {
            if (settings(id).enabled()) {
                ProviderInfo info = provider.info();
                Map<String, String> redacted = new LinkedHashMap<>();
                settings(id).options().forEach((key, value) -> redacted.put(key,
                        key.toLowerCase(java.util.Locale.ROOT).matches(".*(key|token|secret|password).*")
                                ? "***" : value));
                result.add(new ProviderInfo(id, info.displayName(), info.spiVersion(), info.capabilities(), redacted));
            }
        });
        return List.copyOf(result);
    }

    public ChatResponse chat(String requestedProvider, ChatRequest request) throws GatewayException {
        validate(request);
        String id = requestedProvider == null ? config.defaultProvider() : requestedProvider;
        LlmProvider provider = providers.get(id);
        if (provider == null) {
            throw error(ErrorCode.PROVIDER_NOT_FOUND, "provider not found: " + id, id);
        }
        if (!settings(id).enabled()) {
            throw error(ErrorCode.PROVIDER_DISABLED, "provider disabled: " + id, id);
        }
        long start = System.nanoTime();
        int budget = request.timeoutMs() == null ? config.requestTimeoutMs() : request.timeoutMs();
        long deadline = start + TimeUnit.MILLISECONDS.toNanos(budget);
        String requestId = UUID.randomUUID().toString();
        ProviderContext context = new ProviderContext() {
            public Duration remainingTimeout() {
                return Duration.ofNanos(Math.max(0, deadline - System.nanoTime()));
            }
            public String requestId() { return requestId; }
            public Map<String, String> settings() { return Map.copyOf(GatewayService.this.settings(id).options()); }
            public void log(String message) { LoggerFactory.getLogger(GatewayService.class).info("{}", message); }
        };
        for (int attempt = 0; ; attempt++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw error(ErrorCode.TIMEOUT, "request budget exceeded", id);
            }
            var future = executor.submit(() -> provider.invoke(request, context));
            try {
                ChatResponse response = future.get(remaining, TimeUnit.NANOSECONDS);
                if (response == null || response.text() == null || response.finishReason() == null
                        || response.usage() == null || response.usage().promptTokens() < 0
                        || response.usage().completionTokens() < 0) {
                    throw error(ErrorCode.INVALID_RESPONSE, "provider returned invalid response", id);
                }
                return new ChatResponse(response.text(), response.finishReason(), response.usage(), id,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), requestId);
            } catch (TimeoutException e) {
                future.cancel(true);
                throw error(ErrorCode.TIMEOUT, "request budget exceeded", id);
            } catch (InterruptedException e) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw error(ErrorCode.INTERNAL, "request interrupted", id);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof GatewayException failure) {
                    if (failure.retriable() && attempt < config.maxRetries()) {
                        continue;
                    }
                    throw new GatewayException(failure.code(), failure.getMessage(), failure.retriable(), id, failure);
                }
                throw error(ErrorCode.INTERNAL, "provider failed unexpectedly", id);
            }
        }
    }

    private static void validate(ChatRequest request) throws GatewayException {
        if (request == null || request.messages() == null || request.messages().isEmpty()
                || request.messages().size() > 64) {
            throw error(ErrorCode.INVALID_REQUEST, "messages must contain 1..64 items", null);
        }
        for (var message : request.messages()) {
            if (message == null || message.role() == null || message.content() == null
                    || message.content().isBlank()
                    || message.content().getBytes(StandardCharsets.UTF_8).length > 102400) {
                throw error(ErrorCode.INVALID_REQUEST, "message role/content invalid (content limit 100 KiB)", null);
            }
        }
        if (request.maxTokens() != null && request.maxTokens() <= 0
                || request.timeoutMs() != null && request.timeoutMs() <= 0
                || request.temperature() != null && (!Double.isFinite(request.temperature())
                    || request.temperature() < 0 || request.temperature() > 2)) {
            throw error(ErrorCode.INVALID_REQUEST, "maxTokens/timeoutMs must be positive; temperature in [0,2]", null);
        }
    }

    private static GatewayException error(ErrorCode code, String message, String id) {
        return new GatewayException(code, message, false, id);
    }

    @Override
    public void close() { executor.shutdownNow(); }
}
