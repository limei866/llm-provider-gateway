package io.llmgw.core.testsupport;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.util.Map;
import java.util.Set;

/** Provider used to exercise the built-in (class path) discovery branch. */
public final class BuiltInTestProvider implements LlmProvider {

    @Override
    public ProviderInfo info() {
        return new ProviderInfo("builtin-test", "Built-in Test", "1", Set.of("text.chat"),
                Map.of("apiKey", "secret-value", "model", "test-1"));
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) {
        return new ChatResponse("builtin", "stop", Usage.UNKNOWN, "builtin-test", 0, null);
    }
}
