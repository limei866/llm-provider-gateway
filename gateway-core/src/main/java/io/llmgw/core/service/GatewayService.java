package io.llmgw.core.service;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.core.loader.PluginLoader;
import io.llmgw.core.loader.PluginLoader.DiscoveredProvider;
import io.llmgw.core.loader.ProviderRegistry;
import io.llmgw.core.loader.ProviderRegistry.RegisteredProvider;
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
import org.slf4j.MDC;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * CLI 使用的入口：校验请求、选择 Provider、执行时间预算并统一响应格式。
 *
 * <p>超时分为两层。Provider 本身应遵守 {@link ProviderContext#remainingTimeout()}，
 * 服务额外还会把调用放到守护线程上执行，预算耗尽时以 {@code TIMEOUT} 放弃。正是第二层
 * 保证了行为异常的 Provider 不会把进程挂死。
 */
public final class GatewayService implements AutoCloseable {

    /** 单条消息正文的上限，单位为 UTF-8 字节。 */
    public static final int MAX_CONTENT_BYTES = 100 * 1024;

    /** 单次请求中消息条数的上限。 */
    public static final int MAX_MESSAGES = 64;

    private static final Logger LOG = LoggerFactory.getLogger(GatewayService.class);

    private final GatewayConfig config;
    private final ProviderRegistry registry;
    private final PluginLoader pluginLoader;
    private final ExecutorService executor;

    /**
     * 基于已组装好的注册表创建服务。
     *
     * @throws GatewayException {@code CONFIG_INVALID}——{@code defaultProvider} 未被发现；
     *                          这属于配置问题，而不是请求本身有问题
     */
    public GatewayService(GatewayConfig config, ProviderRegistry registry) throws GatewayException {
        this(config, registry, null);
    }

    private GatewayService(GatewayConfig config, ProviderRegistry registry, PluginLoader pluginLoader)
            throws GatewayException {
        if (config == null || registry == null) {
            throw new GatewayException(ErrorCode.CONFIG_INVALID,
                    "config and registry are required", false, null);
        }
        this.config = config;
        this.registry = registry;
        this.pluginLoader = pluginLoader;
        String defaultProvider = config.defaultProvider();
        if (registry.find(defaultProvider).isEmpty()) {
            throw new GatewayException(ErrorCode.CONFIG_INVALID,
                    "defaultProvider '" + defaultProvider + "' was not discovered; check the plugins directory",
                    false, null);
        }
        this.executor = Executors.newCachedThreadPool(new DaemonThreadFactory());
    }

    /**
     * 加载插件目录、应用配置，返回一个可直接使用的服务。
     *
     * @throws GatewayException {@code CONFIG_INVALID}——默认 Provider 缺失
     */
    public static GatewayService open(GatewayConfig config) throws GatewayException {
        PluginLoader pluginLoader = new PluginLoader();
        ProviderRegistry registry = new ProviderRegistry();
        for (DiscoveredProvider discovered : pluginLoader.load(config.pluginsDir())) {
            String id = providerId(discovered.provider());
            if (id == null) {
                continue;
            }
            GatewayConfig.ProviderSettings settings = config.providers().getOrDefault(
                    id, GatewayConfig.ProviderSettings.DEFAULT);
            registry.register(discovered.provider(), settings);
        }
        for (String id : config.providers().keySet()) {
            if (registry.find(id).isEmpty()) {
                LOG.info("provider '{}' is configured but was not discovered, ignored", id);
            }
        }
        return new GatewayService(config, registry, pluginLoader);
    }

    /**
     * 发送一次请求。
     *
     * @param request         统一请求；在调用任何东西之前先做校验
     * @param providerIdOrNull Provider id；为 {@code null} 时使用 {@code defaultProvider}
     * @return 统一响应，带有 {@code requestId}、{@code latencyMs} 和实际注册的 id
     */
    public ChatResponse chat(ChatRequest request, String providerIdOrNull) throws GatewayException {
        validate(request);
        String providerId = providerIdOrNull == null || providerIdOrNull.isBlank()
                ? config.defaultProvider() : providerIdOrNull;
        RegisteredProvider registered = registry.find(providerId)
                .orElseThrow(() -> new GatewayException(ErrorCode.PROVIDER_NOT_FOUND,
                        "provider '" + providerId + "' was not found; run 'providers' to list available ids",
                        false, providerId));
        if (!registered.enabled()) {
            throw new GatewayException(ErrorCode.PROVIDER_DISABLED,
                    "provider '" + providerId + "' is disabled in the configuration", false, providerId);
        }

        String requestId = UUID.randomUUID().toString();
        long budgetMs = resolveBudget(request, registered);
        long startNanos = System.nanoTime();
        long deadline = startNanos + TimeUnit.MILLISECONDS.toNanos(budgetMs);
        // 0.1.0 最多重试一次：maxRetries > 0 即开启第二次尝试，
        // 超出 1 的数值故意忽略（每次重试共用原始时间预算）。
        int attempts = config.maxRetries() > 0 ? 2 : 1;

        try (MDC.MDCCloseable ignored = MDC.putCloseable("requestId", requestId)) {
            GatewayException last = null;
            for (int attempt = 1; attempt <= attempts; attempt++) {
                try {
                    ChatResponse response = invokeOnce(registered, providerId, request, requestId, deadline);
                    long latencyMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                    Usage usage = response.usage() == null ? Usage.UNKNOWN : response.usage();
                    return new ChatResponse(response.text(), response.finishReason(), usage,
                            providerId, latencyMs, requestId);
                } catch (GatewayException e) {
                    GatewayException normalized = withProviderId(e, providerId);
                    last = normalized;
                    if (!shouldRetry(normalized, attempt, attempts)) {
                        throw normalized;
                    }
                    LOG.debug("retrying provider '{}' after retriable {}: {}",
                            providerId, normalized.code(), normalized.getMessage());
                }
            }
            throw last == null
                    ? new GatewayException(ErrorCode.INTERNAL, "no attempt was made", false, providerId)
                    : last;
        }
    }

    /** 被禁用时会隐藏的 Provider，按注册顺序排列。 */
    public List<ProviderInfo> providers() {
        return registry.listEnabled();
    }

    @Override
    public void close() {
        executor.shutdownNow();
        if (pluginLoader != null) {
            pluginLoader.close();
        }
    }

    private ChatResponse invokeOnce(RegisteredProvider registered, String providerId, ChatRequest request,
                                    String requestId, long deadline) throws GatewayException {
        LlmProvider provider = registered.provider();
        Callable<ChatResponse> call = () -> {
            ProviderContext context = new CallContext(providerId, requestId, registered.options(),
                    Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
            ChatResponse response = provider.invoke(request, context);
            if (response == null) {
                throw new GatewayException(ErrorCode.INVALID_RESPONSE,
                        "provider '" + providerId + "' returned a null response", false, providerId);
            }
            return response;
        };
        Future<ChatResponse> future;
        try {
            future = executor.submit(call);
        } catch (RejectedExecutionException e) {
            throw new GatewayException(ErrorCode.INTERNAL, "gateway service is closed", false, providerId, e);
        }
        long waitMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
        try {
            return future.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new GatewayException(ErrorCode.TIMEOUT,
                    "provider '" + providerId + "' did not answer within the time budget", false, providerId);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new GatewayException(ErrorCode.INTERNAL,
                    "interrupted while waiting for provider '" + providerId + "'", false, providerId, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof GatewayException gatewayException) {
                throw gatewayException;
            }
            String reason = cause == null ? "unknown" : cause.toString();
            throw new GatewayException(ErrorCode.INTERNAL,
                    "provider '" + providerId + "' failed: " + reason, false, providerId, cause);
        }
    }

    private boolean shouldRetry(GatewayException error, int attempt, int attempts) {
        if (attempt >= attempts) {
            return false;
        }
        // 只有上游故障才给第二次机会。TIMEOUT 不重试：
        // 预算已经耗尽，再试一次也会立刻失败。
        return error.code() == ErrorCode.UPSTREAM_ERROR && error.retriable();
    }

    private long resolveBudget(ChatRequest request, RegisteredProvider registered) {
        if (request.timeoutMs() != null) {
            return request.timeoutMs();
        }
        String override = registered.options().get("timeoutMs");
        if (override != null && !override.isBlank()) {
            try {
                long value = Long.parseLong(override.trim());
                if (value > 0) {
                    return value;
                }
                LOG.warn("provider timeoutMs '{}' is not positive, falling back to the default", override);
            } catch (NumberFormatException e) {
                LOG.warn("provider timeoutMs '{}' is not a number, falling back to the default", override);
            }
        }
        return config.requestTimeoutMs();
    }

    private static GatewayException withProviderId(GatewayException error, String providerId) {
        if (error.providerId() != null) {
            return error;
        }
        return new GatewayException(error.code(), error.getMessage(), error.retriable(), providerId, error);
    }

    private static void validate(ChatRequest request) throws GatewayException {
        if (request == null) {
            throw invalid("request must not be null");
        }
        List<Message> messages = request.messages();
        if (messages == null || messages.isEmpty()) {
            throw invalid("messages must not be empty");
        }
        if (messages.size() > MAX_MESSAGES) {
            throw invalid("messages must not exceed " + MAX_MESSAGES + " entries, got " + messages.size());
        }
        for (int i = 0; i < messages.size(); i++) {
            Message message = messages.get(i);
            if (message == null) {
                throw invalid("messages[" + i + "] must not be null");
            }
            if (message.role() == null) {
                throw invalid("messages[" + i + "].role must be one of SYSTEM, USER, ASSISTANT");
            }
            if (message.content() == null) {
                throw invalid("messages[" + i + "].content must not be null");
            }
            if (message.content().isBlank()) {
                throw invalid("messages[" + i + "].content must not be empty");
            }
            int bytes = message.content().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_CONTENT_BYTES) {
                throw invalid("messages[" + i + "].content is " + bytes
                        + " bytes, the limit is " + MAX_CONTENT_BYTES);
            }
        }
        Integer maxTokens = request.maxTokens();
        if (maxTokens != null && maxTokens <= 0) {
            throw invalid("maxTokens must be > 0, got " + maxTokens);
        }
        Double temperature = request.temperature();
        if (temperature != null && (temperature < 0 || temperature > 2)) {
            throw invalid("temperature must be within [0, 2], got " + temperature);
        }
        Integer timeoutMs = request.timeoutMs();
        if (timeoutMs != null && timeoutMs <= 0) {
            throw invalid("timeoutMs must be > 0, got " + timeoutMs);
        }
    }

    private static GatewayException invalid(String message) {
        return new GatewayException(ErrorCode.INVALID_REQUEST, message, false, null);
    }

    private static String providerId(LlmProvider provider) {
        try {
            ProviderInfo info = provider.info();
            return info == null ? null : info.id();
        } catch (RuntimeException e) {
            LOG.warn("provider {} cannot describe itself and was skipped: {}",
                    provider.getClass().getName(), e.toString());
            return null;
        }
    }

    /** 每次调用时交给 Provider 的上下文。 */
    private record CallContext(String providerId, String requestId, Map<String, String> settings,
                               long remainingMs) implements ProviderContext {

        @Override
        public Duration remainingTimeout() {
            return Duration.ofMillis(remainingMs);
        }

        @Override
        public void log(String message) {
            LOG.debug("[{}] {}", providerId, message);
        }
    }

    private static final class DaemonThreadFactory implements ThreadFactory {

        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "llmgw-call-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
