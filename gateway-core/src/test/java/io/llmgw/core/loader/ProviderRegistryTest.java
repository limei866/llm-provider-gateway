package io.llmgw.core.loader;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderRegistryTest {

    private static final class FakeProvider implements LlmProvider {

        private final ProviderInfo info;

        private FakeProvider(ProviderInfo info) {
            this.info = info;
        }

        @Override
        public ProviderInfo info() {
            return info;
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            return new ChatResponse("text", "stop", Usage.UNKNOWN, info.id(), 0, null);
        }
    }

    private static ProviderInfo info(String id, Map<String, String> config) {
        return new ProviderInfo(id, "Name " + id, "1", Set.of("text.chat"), config);
    }

    private static GatewayConfig.ProviderSettings enabled(Map<String, String> options) {
        return new GatewayConfig.ProviderSettings(true, options);
    }

    @Test
    void firstProviderWinsWhenIdsCollide() {
        ProviderRegistry registry = new ProviderRegistry();
        LlmProvider first = new FakeProvider(info("same", Map.of()));
        LlmProvider second = new FakeProvider(info("same", Map.of()));
        registry.register(first, enabled(Map.of()));
        registry.register(second, enabled(Map.of()));

        assertThat(registry.find("same")).isPresent();
        assertThat(registry.find("same").orElseThrow().provider()).isSameAs(first);
        assertThat(registry.listEnabled()).hasSize(1);
    }

    @Test
    void disabledProviderIsKeptButHiddenFromTheList() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new FakeProvider(info("mock", Map.of())), enabled(Map.of()));
        registry.register(new FakeProvider(info("completion", Map.of())),
                new GatewayConfig.ProviderSettings(false, Map.of()));

        assertThat(registry.find("completion")).isPresent();
        assertThat(registry.find("completion").orElseThrow().enabled()).isFalse();
        assertThat(registry.listEnabled()).extracting(ProviderInfo::id).containsExactly("mock");
    }

    @Test
    void secretValuesAreMaskedInProviderInfo() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new FakeProvider(info("mock", Map.of(
                "apiKey", "fake-secret",
                "accessToken", "token-value",
                "password", "dummy-password",
                "model", "local-1"))), enabled(Map.of()));

        Map<String, String> config = registry.listEnabled().get(0).config();

        assertThat(config).containsEntry("apiKey", "***")
                .containsEntry("accessToken", "***")
                .containsEntry("password", "***")
                .containsEntry("model", "local-1");
        assertThat(config.values()).doesNotContain("fake-secret", "token-value", "dummy-password");
    }

    @Test
    void providerWithoutIdIsNotRegistered() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new FakeProvider(new ProviderInfo(" ", "Blank", "1", Set.of(), Map.of())),
                enabled(Map.of()));

        assertThat(registry.listEnabled()).isEmpty();
    }

    @Test
    void providerThatFailsToDescribeItselfIsNotRegistered() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new LlmProvider() {
            @Override
            public ProviderInfo info() {
                throw new IllegalStateException("boom");
            }

            @Override
            public ChatResponse invoke(ChatRequest request, ProviderContext context) {
                return null;
            }
        }, enabled(Map.of()));

        assertThat(registry.listEnabled()).isEmpty();
    }

    @Test
    void settingsAreKeptOnTheRegisteredProvider() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new FakeProvider(info("mock", Map.of())),
                enabled(Map.of("delayMs", "250", "failMode", "none")));

        ProviderRegistry.RegisteredProvider registered = registry.find("mock").orElseThrow();

        assertThat(registered.enabled()).isTrue();
        assertThat(registered.options()).containsEntry("delayMs", "250").containsEntry("failMode", "none");
    }

    @Test
    void missingSettingsFallBackToEnabledDefaults() {
        ProviderRegistry registry = new ProviderRegistry();
        registry.register(new FakeProvider(info("mock", Map.of())), null);

        ProviderRegistry.RegisteredProvider registered = registry.find("mock").orElseThrow();

        assertThat(registered.enabled()).isTrue();
        assertThat(registered.options()).isEmpty();
    }

    @Test
    void unknownIdIsEmpty() {
        ProviderRegistry registry = new ProviderRegistry();

        assertThat(registry.find("nope")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }
}
