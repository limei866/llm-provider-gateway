package io.llmgw.cli.testsupport;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.Message;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Providers discovered through {@code META-INF/services} while the CLI tests run. They stand in
 * for the built-in mock and let the tests cover every exit code without starting a server.
 */
public final class TestProviders {

    private TestProviders() {
    }

    private static ProviderInfo info(String id) {
        return new ProviderInfo(id, "Test " + id, "1", Set.of("text.chat"), Map.of());
    }

    private static String lastContent(ChatRequest request) {
        List<Message> messages = request.messages();
        return messages.isEmpty() ? "" : messages.get(messages.size() - 1).content();
    }

    /** Echoes the last message; used for the success path. */
    public static final class Echo implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("fake");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            return new ChatResponse("echo:" + lastContent(request), "stop",
                    new Usage(2, 3), "fake", 0, null);
        }
    }

    /** Sleeps longer than the test budget so the core timeout fires. */
    public static final class Slow implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("slow");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GatewayException(ErrorCode.INTERNAL, "interrupted", false, "slow");
            }
            return new ChatResponse("late", "stop", Usage.UNKNOWN, "slow", 0, null);
        }
    }

    /** Fails with a retriable upstream error. */
    public static final class UpstreamError implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("upstream-error");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
            throw new GatewayException(ErrorCode.UPSTREAM_ERROR, "upstream boom", true, "upstream-error");
        }
    }

    /** Fails with a non-retriable upstream error. */
    public static final class BadRequest implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("bad-request");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException {
            throw new GatewayException(ErrorCode.UPSTREAM_ERROR, "bad request", false, "bad-request");
        }
    }

    /** Returns nothing, which the core must turn into INVALID_RESPONSE. */
    public static final class InvalidResponse implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("invalid");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            return null;
        }
    }

    /** Throws an unchecked exception, which the core must turn into INTERNAL. */
    public static final class InternalFailure implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("internal");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            throw new IllegalStateException("kaboom");
        }
    }

    /** Looks like any other provider but is disabled in the test config. */
    public static final class Disabled implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("disabled");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            return new ChatResponse("disabled", "stop", Usage.UNKNOWN, "disabled", 0, null);
        }
    }

    /** Writes one debug line through the provider context. */
    public static final class Chatty implements LlmProvider {

        @Override
        public ProviderInfo info() {
            return TestProviders.info("chatty");
        }

        @Override
        public ChatResponse invoke(ChatRequest request, ProviderContext context) {
            context.log("map messages->prompt");
            return new ChatResponse("chatty", "stop", Usage.UNKNOWN, "chatty", 0, null);
        }
    }
}
