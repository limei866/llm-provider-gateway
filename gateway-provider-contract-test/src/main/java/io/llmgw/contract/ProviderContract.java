package io.llmgw.contract;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reusable public contract tests; extension developers provide a local fixture. */
public abstract class ProviderContract {
    protected abstract LlmProvider provider();
    protected abstract ProviderContext context();
    protected abstract String expectedText();

    @Test
    public void contractSuccess() throws Exception {
        var implementation = provider();
        assertEquals(LlmProvider.SPI_VERSION, implementation.info().spiVersion());
        assertTrue(implementation.info().capabilities().contains("text.chat"));
        var response = implementation.invoke(new ChatRequest(
                List.of(new Message(Message.Role.USER, "hello")), 100, 0.5, 1000, Map.of()), context());
        assertEquals(expectedText(), response.text());
        assertEquals("stop", response.finishReason());
        assertEquals(implementation.info().id(), response.providerId());
        assertEquals(context().requestId(), response.requestId());
    }
}
