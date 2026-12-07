package io.llmgw.spi;

/**
 * Service Provider Interface（SPI）。实现类通过
 * {@code META-INF/services/io.llmgw.spi.LlmProvider} 被发现，并且只能依赖本模块。
 */
public interface LlmProvider {

    /** SPI 主版本号。提升该版本号意味着契约发生了不兼容变更。 */
    String SPI_VERSION = "1";

    ProviderInfo info();

    ChatResponse invoke(ChatRequest request, ProviderContext context) throws GatewayException;

    default boolean healthy() {
        return true;
    }
}
