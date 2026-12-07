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
 * CLI 测试运行时通过 {@code META-INF/services} 发现的各个 Provider。它们代替内置的
 * mock Provider，让测试无需启动服务器就能覆盖所有退出码。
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

    /** 回显最后一条消息，用于成功路径。 */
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

    /** 睡眠时间超过测试设定的预算，以便触发核心层的 timeout。 */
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

    /** 抛出可重试的上游错误。 */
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

    /** 抛出不可重试的上游错误。 */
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

    /** 不返回任何内容，核心层必须把它转成 INVALID_RESPONSE。 */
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

    /** 抛出非受检异常，核心层必须把它转成 INTERNAL。 */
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

    /** 看起来和其他 Provider 一样，但在测试配置里被禁用。 */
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

    /** 通过 Provider 上下文写一行 debug 日志。 */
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
