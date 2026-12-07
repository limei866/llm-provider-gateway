package io.llmgw.core.config;

import java.nio.file.Path;
import java.util.Map;

/**
 * {@code config/gateway.yml} 的不可变视图。
 *
 * <p>所有字段在创建时都已校验并解析完毕：{@code pluginsDir} 是绝对路径（基于
 * {@code app.home} 解析），超时时间为正数，{@code defaultProvider} 指向
 * {@link #providers} 中一个已启用的 provider。
 *
 * @param version          配置 schema 版本，当前为 1
 * @param pluginsDir       扫描 provider jar 的绝对目录
 * @param defaultProvider  请求未指定 provider 时使用的 provider id
 * @param requestTimeoutMs 每次调用的默认时间预算，单位毫秒
 * @param maxRetries       可重试失败时的额外尝试次数；0 表示不重试
 * @param providers        以 provider id 为键的各 provider 配置
 */
public record GatewayConfig(
        int version,
        Path pluginsDir,
        String defaultProvider,
        int requestTimeoutMs,
        int maxRetries,
        Map<String, ProviderSettings> providers) {

    /**
     * 单个 provider 的配置。{@code options} 把任意键值统一保存为字符串，
     * 以便 provider 通过 {@code ProviderContext.settings()} 读取。
     */
    public record ProviderSettings(boolean enabled, Map<String, String> options) {

        /** provider 已被发现、但配置文件中未提及时使用的默认配置。 */
        public static final ProviderSettings DEFAULT = new ProviderSettings(true, Map.of());
    }
}
