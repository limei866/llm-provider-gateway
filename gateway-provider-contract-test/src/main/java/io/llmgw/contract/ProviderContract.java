package io.llmgw.contract;

import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderContext;
import io.llmgw.spi.ProviderInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 任何 Provider 都必须满足的公开语义。Provider 模块继承本类并提供三组夹具：
 * 正常上下文、上游失败上下文、慢上游上下文。
 *
 * <p>空 messages 等请求侧校验由 Core 负责，这里不重复要求。
 */
public abstract class ProviderContract {

    protected abstract LlmProvider provider();

    protected abstract ChatRequest sampleRequest();

    /** 正常路径：上游可用、预算充足。 */
    protected abstract ProviderContext context();

    /** 上游失败路径：连接被拒绝、或注入 5xx 错误。 */
    protected abstract ProviderContext failureContext();

    /** 慢上游路径：剩余预算很小，Provider 必须在预算内抛 TIMEOUT，不能挂住。 */
    protected abstract ProviderContext slowContext();

    @Test
    void info_hasStableIdAndVersion() {
        ProviderInfo info = provider().info();

        assertNotNull(info.id());
        assertNotNull(info.capabilities());
        assertEquals(majorVersion(info.spiVersion()), LlmProvider.SPI_VERSION);
        assertTrue(info.capabilities().contains("text.chat"));
    }

    @Test
    void invoke_returnsUnifiedResponse() throws Exception {
        ChatResponse response = provider().invoke(sampleRequest(), context());

        assertNotNull(response);
        assertNotNull(response.finishReason());
        assertNotNull(response.usage());
    }

    @Test
    void invoke_upstreamFailure_throwsGatewayException() {
        GatewayException error = assertThrows(GatewayException.class,
                () -> provider().invoke(sampleRequest(), failureContext()));

        assertEquals(ErrorCode.UPSTREAM_ERROR, error.code());
        assertTrue(error.retriable());
    }

    @Test
    void invoke_respectsRemainingTimeout() {
        long start = System.nanoTime();
        GatewayException error = assertThrows(GatewayException.class,
                () -> provider().invoke(sampleRequest(), slowContext()));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(ErrorCode.TIMEOUT, error.code());
        assertTrue(elapsedMs < 3000, "Provider 没有在预算内返回，耗时 " + elapsedMs + " ms");
    }

    private static String majorVersion(String spiVersion) {
        if (spiVersion == null) {
            return "";
        }
        int dot = spiVersion.indexOf('.');
        return dot < 0 ? spiVersion : spiVersion.substring(0, dot);
    }
}
