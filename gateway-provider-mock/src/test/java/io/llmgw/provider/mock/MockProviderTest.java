package io.llmgw.provider.mock;

import io.llmgw.contract.ProviderContract;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.Usage;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MockProviderTest extends ProviderContract {

    @Override
    protected LlmProvider provider() {
        return new MockProvider();
    }

    @Override
    protected Map<String, String> normalSettings() {
        return Map.of();
    }

    @Override
    protected Map<String, String> failingSettings() {
        return Map.of("failMode", "error500");
    }

    @Override
    protected String expectedText() {
        return "[mock] 收到 1 条消息，最后一条：hello";
    }

    @Test
    void replyIsDeterministicAndDependsOnInput() throws Exception {
        var context = context(normalSettings(), Duration.ofSeconds(1));
        assertEquals(expectedText(), provider().invoke(request(), context).text());
        assertEquals(expectedText(), provider().invoke(request(), context).text());
        ChatRequest different = new ChatRequest(List.of(new Message(Message.Role.USER, "another")),
                null, null, null, null);
        assertEquals("[mock] 收到 1 条消息，最后一条：another", provider().invoke(different, context).text());
        assertEquals(Usage.UNKNOWN, provider().invoke(request(), context).usage());
    }

    @Test
    void characterLimitSetsLengthFinishReason() throws Exception {
        ChatRequest limited = new ChatRequest(request().messages(), 3, null, null, null);
        var result = provider().invoke(limited, context(normalSettings(), Duration.ofSeconds(1)));
        assertEquals("[mo", result.text());
        assertEquals("length", result.finishReason());
    }

    @Test
    void unicodePreviewDoesNotSplitSurrogatePairs() throws Exception {
        ChatRequest unicode = new ChatRequest(List.of(new Message(Message.Role.USER, "😀".repeat(41))),
                null, null, null, null);
        var result = provider().invoke(unicode, context(normalSettings(), Duration.ofSeconds(1)));
        assertEquals("[mock] 收到 1 条消息，最后一条：" + "😀".repeat(40), result.text());
    }

    @Test
    void injectionAndDelayUseDocumentedErrors() {
        for (var pair : Map.of("timeout", ErrorCode.TIMEOUT, "malformed", ErrorCode.INVALID_RESPONSE,
                "unknown", ErrorCode.CONFIG_INVALID).entrySet()) {
            assertEquals(pair.getValue(), assertThrows(GatewayException.class, () -> provider().invoke(request(),
                    context(Map.of("failMode", pair.getKey()), Duration.ofSeconds(1)))).code());
        }
        assertEquals(ErrorCode.TIMEOUT, assertThrows(GatewayException.class, () -> provider().invoke(request(),
                context(Map.of("delayMs", "1000"), Duration.ofMillis(20)))).code());
    }

    @Test
    void invalidDelayIsAConfigurationError() {
        for (String invalid : List.of("-1", "abc")) {
            assertEquals(ErrorCode.CONFIG_INVALID, assertThrows(GatewayException.class,
                    () -> provider().invoke(request(), context(Map.of("delayMs", invalid),
                            Duration.ofSeconds(1)))).code());
        }
    }
}
