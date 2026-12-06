package io.llmgw.core.service;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.core.loader.ProviderRegistry;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class GatewayServiceTest {

    @TempDir
    Path tempDir;

    private static final class FakeProvider implements LlmProvider {

        private final String id;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<Duration> budgets = new CopyOnWriteArrayList<>();
        private Duration delay = Duration.ZERO;
        private GatewayException failure;
        private int failingCalls;
        private boolean returnNull;
        private RuntimeException runtimeFailure;

        private FakeProvider(String id) {
            this.id = id;
        }

        @Override
        public ProviderInfo info() {
            return new ProviderInfo(id, "Name " + id, "1", Set.of("text.chat"), Map.of());
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
            int call = calls.incrementAndGet();
            budgets.add(context.remainingTimeout());
            if (!delay.isZero()) {
                try {
                    Thread.sleep(delay.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new GatewayException(ErrorCode.INTERNAL, "interrupted", false, id);
                }
            }
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (returnNull) {
                return null;
            }
            if (failure != null && call <= failingCalls) {
                throw failure;
            }
            return new ChatResponse("answer", "stop", null, "self-reported", 0, null);
        }
    }

    private GatewayConfig config(String defaultProvider, int timeoutMs, int maxRetries) {
        return config(defaultProvider, timeoutMs, maxRetries, Map.of());
    }

    private GatewayConfig config(String defaultProvider, int timeoutMs, int maxRetries,
                                 Map<String, String> options) {
        return new GatewayConfig(1, tempDir.resolve("plugins"), defaultProvider, timeoutMs, maxRetries,
                Map.of(defaultProvider, new GatewayConfig.ProviderSettings(true, options)));
    }

    private GatewayService service(FakeProvider provider, GatewayConfig config) throws Exception {
        ProviderRegistry registry = new ProviderRegistry();
        GatewayConfig.ProviderSettings settings = config.providers().getOrDefault(
                provider.id, GatewayConfig.ProviderSettings.DEFAULT);
        registry.register(provider, settings);
        return new GatewayService(config, registry);
    }

    private static ChatRequest request(String content) {
        return new ChatRequest(List.of(new Message(Message.Role.USER, content)),
                null, null, null, Map.of());
    }

    private static GatewayException failureOf(GatewayService service, ChatRequest request, String providerId) {
        return catchThrowableOfType(() -> service.chat(request, providerId), GatewayException.class);
    }

    @Test
    void successfulCallIsNormalised() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        try (GatewayService service = service(provider, config("fake", 1000, 0))) {
            ChatResponse response = service.chat(request("hello"), null);

            assertThat(response.text()).isEqualTo("answer");
            assertThat(response.finishReason()).isEqualTo("stop");
            assertThat(response.providerId()).isEqualTo("fake");
            assertThat(response.usage()).isEqualTo(Usage.UNKNOWN);
            assertThat(response.requestId()).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
            assertThat(response.latencyMs()).isGreaterThanOrEqualTo(0);
        }
    }

    @Test
    void providerGetsAPositiveRemainingBudget() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        try (GatewayService service = service(provider, config("fake", 1200, 0))) {
            service.chat(request("hello"), "fake");

            assertThat(provider.budgets).hasSize(1);
            assertThat(provider.budgets.get(0).toMillis()).isPositive().isLessThanOrEqualTo(1200);
        }
    }

    @Test
    void unknownProviderIsRejected() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        try (GatewayService service = service(provider, config("fake", 1000, 0))) {
            GatewayException error = failureOf(service, request("hello"), "ghost");

            assertThat(error.code()).isEqualTo(ErrorCode.PROVIDER_NOT_FOUND);
            assertThat(error.providerId()).isEqualTo("ghost");
            assertThat(provider.calls).hasValue(0);
        }
    }

    @Test
    void disabledProviderIsRejected() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(provider, new GatewayConfig.ProviderSettings(false, Map.of()));
        GatewayConfig config = new GatewayConfig(1, tempDir.resolve("plugins"), "fake", 1000, 0,
                Map.of("fake", new GatewayConfig.ProviderSettings(true, Map.of())));
        try (GatewayService service = new GatewayService(config, registry)) {
            GatewayException error = failureOf(service, request("hello"), "fake");

            assertThat(error.code()).isEqualTo(ErrorCode.PROVIDER_DISABLED);
            assertThat(provider.calls).hasValue(0);
        }
    }

    @Test
    void slowProviderHitsTheHardTimeout() throws Exception {
        FakeProvider provider = new FakeProvider("slow");
        provider.delay = Duration.ofSeconds(10);
        try (GatewayService service = service(provider, config("slow", 300, 0))) {
            long start = System.nanoTime();
            GatewayException error = failureOf(service, request("hello"), null);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(error.code()).isEqualTo(ErrorCode.TIMEOUT);
            assertThat(elapsedMs).isLessThan(3000);
        }
    }

    @Test
    void requestTimeoutOverridesConfig() throws Exception {
        FakeProvider provider = new FakeProvider("slow");
        provider.delay = Duration.ofSeconds(5);
        try (GatewayService service = service(provider, config("slow", 2000, 0))) {
            ChatRequest fast = new ChatRequest(
                    List.of(new Message(Message.Role.USER, "hi")), null, null, 150, Map.of());
            long start = System.nanoTime();
            GatewayException error = failureOf(service, fast, null);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(error.code()).isEqualTo(ErrorCode.TIMEOUT);
            assertThat(elapsedMs).isLessThan(1500);
        }
    }

    @Test
    void providerTimeoutFromSettingsOverridesConfig() throws Exception {
        FakeProvider provider = new FakeProvider("slow");
        provider.delay = Duration.ofSeconds(5);
        try (GatewayService service = service(provider,
                config("slow", 2000, 0, Map.of("timeoutMs", "150")))) {
            long start = System.nanoTime();
            GatewayException error = failureOf(service, request("hi"), null);
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;

            assertThat(error.code()).isEqualTo(ErrorCode.TIMEOUT);
            assertThat(elapsedMs).isLessThan(1500);
        }
    }

    @Test
    void invalidRequestsAreRejectedBeforeCallingTheProvider() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        try (GatewayService service = service(provider, config("fake", 1000, 0))) {
            assertInvalid(service, new ChatRequest(List.of(), null, null, null, Map.of()), "messages");
            assertInvalid(service, new ChatRequest(null, null, null, null, Map.of()), "messages");
            assertInvalid(service, new ChatRequest(List.of(new Message(Message.Role.USER, " ")),
                    null, null, null, Map.of()), "content");
            assertInvalid(service, new ChatRequest(
                    List.of(new Message(Message.Role.USER, "hi")), 0, null, null, Map.of()), "maxTokens");
            assertInvalid(service, new ChatRequest(
                    List.of(new Message(Message.Role.USER, "hi")), null, 2.5, null, Map.of()), "temperature");
            assertInvalid(service, new ChatRequest(
                    List.of(new Message(Message.Role.USER, "hi")), null, null, 0, Map.of()), "timeoutMs");
            assertInvalid(service, new ChatRequest(
                    List.of(new Message(null, "hi")), null, null, null, Map.of()), "role");

            List<Message> tooMany = new ArrayList<>();
            for (int i = 0; i < GatewayService.MAX_MESSAGES + 1; i++) {
                tooMany.add(new Message(Message.Role.USER, "hi"));
            }
            assertInvalid(service, new ChatRequest(tooMany, null, null, null, Map.of()), "64");

            String tooLarge = "a".repeat(GatewayService.MAX_CONTENT_BYTES + 1);
            assertInvalid(service, new ChatRequest(
                    List.of(new Message(Message.Role.USER, tooLarge)), null, null, null, Map.of()), "limit");

            assertThat(provider.calls).hasValue(0);
        }
    }

    private static void assertInvalid(GatewayService service, ChatRequest request, String fragment) {
        GatewayException error = failureOf(service, request, null);
        assertThat(error.code()).isEqualTo(ErrorCode.INVALID_REQUEST);
        assertThat(error.getMessage()).contains(fragment);
    }

    @Test
    void runtimeFailureIsNormalisedToInternal() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        provider.runtimeFailure = new IllegalStateException("kaboom");
        try (GatewayService service = service(provider, config("fake", 1000, 0))) {
            GatewayException error = failureOf(service, request("hello"), null);

            assertThat(error.code()).isEqualTo(ErrorCode.INTERNAL);
            assertThat(error.providerId()).isEqualTo("fake");
            assertThat(error.getMessage()).contains("kaboom");
        }
    }

    @Test
    void nullResponseIsAnInvalidResponse() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        provider.returnNull = true;
        try (GatewayService service = service(provider, config("fake", 1000, 0))) {
            GatewayException error = failureOf(service, request("hello"), null);

            assertThat(error.code()).isEqualTo(ErrorCode.INVALID_RESPONSE);
        }
    }

    @Test
    void missingDefaultProviderIsAConfigError() {
        ProviderRegistry empty = new ProviderRegistry();
        GatewayConfig config = config("mock", 1000, 0);

        GatewayException error = catchThrowableOfType(
                () -> new GatewayService(config, empty), GatewayException.class);

        assertThat(error.code()).isEqualTo(ErrorCode.CONFIG_INVALID);
        assertThat(error.getMessage()).contains("mock");
    }

    @Test
    void providersListsEnabledOnesOnly() throws Exception {
        FakeProvider enabled = new FakeProvider("enabled");
        FakeProvider disabled = new FakeProvider("disabled");
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(enabled, new GatewayConfig.ProviderSettings(true, Map.of()));
        registry.register(disabled, new GatewayConfig.ProviderSettings(false, Map.of()));
        GatewayConfig config = config("enabled", 1000, 0);
        try (GatewayService service = new GatewayService(config, registry)) {
            assertThat(service.providers()).extracting(ProviderInfo::id).containsExactly("enabled");
        }
    }

    @Test
    void retriableUpstreamErrorIsRetriedOnce() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        provider.failure = new GatewayException(ErrorCode.UPSTREAM_ERROR, "boom", true, "fake");
        provider.failingCalls = 1;
        try (GatewayService service = service(provider, config("fake", 1000, 1))) {
            ChatResponse response = service.chat(request("hello"), null);

            assertThat(response.text()).isEqualTo("answer");
            assertThat(provider.calls).hasValue(2);
        }
    }

    @Test
    void nonRetriableErrorIsNotRetried() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        provider.failure = new GatewayException(ErrorCode.UPSTREAM_ERROR, "bad request", false, "fake");
        provider.failingCalls = 5;
        try (GatewayService service = service(provider, config("fake", 1000, 1))) {
            GatewayException error = failureOf(service, request("hello"), null);

            assertThat(error.code()).isEqualTo(ErrorCode.UPSTREAM_ERROR);
            assertThat(error.retriable()).isFalse();
            assertThat(provider.calls).hasValue(1);
        }
    }

    @Test
    void timeoutIsNotRetried() throws Exception {
        FakeProvider provider = new FakeProvider("slow");
        provider.delay = Duration.ofSeconds(5);
        try (GatewayService service = service(provider, config("slow", 200, 1))) {
            GatewayException error = failureOf(service, request("hello"), null);

            assertThat(error.code()).isEqualTo(ErrorCode.TIMEOUT);
            assertThat(provider.calls).hasValue(1);
        }
    }

    @Test
    void closeStopsTheWorkerPool() throws Exception {
        FakeProvider provider = new FakeProvider("fake");
        GatewayService service = service(provider, config("fake", 1000, 0));
        service.close();

        GatewayException error = failureOf(service, request("hello"), null);

        assertThat(error.code()).isEqualTo(ErrorCode.INTERNAL);
    }
}
