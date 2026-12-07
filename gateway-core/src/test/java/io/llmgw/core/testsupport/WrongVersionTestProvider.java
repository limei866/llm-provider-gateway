package io.llmgw.core.testsupport;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.util.Map;
import java.util.Set;

/** 声明 SPI 版本 2，因此必须被 1.x 版本的核心跳过。 */
public final class WrongVersionTestProvider implements LlmProvider {

    @Override
    public ProviderInfo info() {
        return new ProviderInfo("wrong-version", "Wrong Version", "2.0", Set.of("text.chat"), Map.of());
    }

    @Override
    public ChatResponse invoke(ChatRequest request, ProviderContext context) {
        return new ChatResponse("wrong", "stop", Usage.UNKNOWN, "wrong-version", 0, null);
    }
}
