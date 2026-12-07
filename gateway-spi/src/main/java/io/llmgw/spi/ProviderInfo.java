package io.llmgw.spi;

import java.util.Map;
import java.util.Set;

/**
 * provider 的自我描述信息，供注册表和 {@code providers} 命令使用。
 *
 * @param id           唯一标识，小写 kebab-case，例如 {@code mock}、{@code completion}
 * @param spiVersion   该 provider 编译所依据的 SPI 主版本号
 * @param capabilities 自由格式的能力标签，例如 {@code text.chat}、{@code deterministic}
 * @param config       脱敏后的配置快照（键名匹配 key|token|secret|password 的项
 *                     会被替换成 ***）
 */
public record ProviderInfo(
        String id,
        String displayName,
        String spiVersion,
        Set<String> capabilities,
        Map<String, String> config) {
}
